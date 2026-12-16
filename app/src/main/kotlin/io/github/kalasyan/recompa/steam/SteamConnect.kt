package io.github.kalasyan.recompa.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.steam.authentication.AuthPollResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSession
import `in`.dragonbra.javasteam.steam.authentication.CredentialsAuthSession
import `in`.dragonbra.javasteam.steam.authentication.IChallengeUrlChanged
import `in`.dragonbra.javasteam.steam.authentication.AuthenticationException
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import `in`.dragonbra.javasteam.steam.steamclient.AsyncJobFailedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CompletableFuture

/**
 * Signing in to Steam from Recompa: by QR (scanned with the Steam app on the phone; the main way)
 * or with name and password and Steam Guard (a code from the app or the email, or approving in the
 * app). Then the account's games are looked up. The password is never kept.
 */
class SteamConnect(private val account: SteamAccount, private val scope: CoroutineScope) {
    sealed interface Step {
        data object Idle : Step
        data object Starting : Step

        /** Show [url] as a QR; it changes now and then. */
        data class Qr(val url: String) : Step
        data object Credentials : Step

        /** Steam Guard asks for a code: from the Steam app, or sent to [email]. */
        data class Code(val email: String?, val wrongBefore: Boolean) : Step

        /** Approve the sign-in in the Steam app on the phone (or, when [codeAllowed], type its code instead). */
        data class ApproveInApp(val codeAllowed: Boolean) : Step
        data object Finishing : Step
        data class Done(val games: Int) : Step
    }

    enum class Problem { UNREACHABLE, DENIED, EXPIRED, WRONG_PASSWORD, RATE_LIMITED, FAILED }

    private val _step = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = _step.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem.asStateFlow()
    private val _detail = MutableStateFlow<String?>(null)

    /** What exactly failed, in a few words for the player to report (no account or addresses). */
    val detail: StateFlow<String?> = _detail.asStateFlow()
    private var job: Job? = null
    private var session: SteamSession? = null
    private var pendingCode: CompletableDeferred<String>? = null

    fun startQr() = run {
        val (s, qr) = begin { it.beginQr(account.deviceName) }
        _step.value = Step.Qr(qr.challengeUrl)
        qr.challengeUrlChanged = IChallengeUrlChanged { changed -> changed?.challengeUrl?.let { _step.value = Step.Qr(it) } }
        finish(s, waitForApproval(qr))
    }

    fun showCredentials() {
        cancel()
        _problem.value = null
        _step.value = Step.Credentials
    }

    fun startCredentials(name: String, password: String) = run {
        val (s, auth) = begin { it.beginCredentials(name.trim(), password, account.guardData(), account.deviceName, authenticator) }
        _step.value = Step.Finishing
        val types = auth.allowedConfirmations.map { it.confirmationType }
        // Steam Guard is handled here, not by JavaSteam 1.8.0: it waits the polling interval in
        // milliseconds instead of seconds (asking Steam hundreds of times a minute, and the
        // approval in the app never got through), and after a code it asks Steam only once, right
        // away, failing when Steam hasn't taken the code yet. Here Steam is asked every interval
        // until it hands over the tokens. Only "no Steam Guard" still goes through JavaSteam.
        val result = when (types.firstOrNull()) {
            EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation ->
                approveInApp(auth, codeAllowed = EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode in types)
            EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode -> withCode(auth, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode, null)
            EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode -> withCode(
                auth, EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode,
                auth.allowedConfirmations.first { it.confirmationType == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode }.associatedMessage ?: "",
            )
            else -> auth.pollingWaitForResult().await()
        }
        finish(s, result)
    }

    /** The code the player typed for Steam Guard. */
    fun submitCode(code: String) {
        pendingCode?.complete(code.trim())
        _step.value = Step.Finishing
    }

    /** While waiting for the approval in the app: type the Steam Guard code from the app instead. */
    fun useCodeInstead() {
        if ((_step.value as? Step.ApproveInApp)?.codeAllowed == true) _step.value = Step.Code(null, false)
    }

    fun cancel() {
        job?.cancel()
        session?.close()
        session = null
        pendingCode?.cancel()
        pendingCode = null
        _step.value = Step.Idle
    }

    private val authenticator = object : IAuthenticator {
        override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> = askCode(null, previousCodeWasIncorrect)
        override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            askCode(email ?: "", previousCodeWasIncorrect)
        // Approving in the app is handled by [approveInApp]; here only as a fallback to a code.
        override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> = CompletableFuture.completedFuture(false)
    }

    private fun askCode(email: String?, wrong: Boolean): CompletableFuture<String> {
        val d = CompletableDeferred<String>().also { pendingCode = it }
        _step.value = Step.Code(email, wrong)
        return scope.future { d.await() }
    }

    /**
     * Connects and starts the sign-in. When Steam's server answers that it can't take it now
     * (TryAnotherCM, busy...) or doesn't answer, it's tried once more on another server.
     */
    private suspend fun <T> begin(start: suspend (SteamSession) -> T): Pair<SteamSession, T> {
        for (attempt in 1..BEGIN_TRIES) {
            val s = SteamSession().also { session = it }
            s.connect()
            try {
                return s to start(s)
            } catch (e: AuthenticationException) {
                if (attempt == BEGIN_TRIES || e.result !in RETRY) throw e
            } catch (e: AsyncJobFailedException) {
                if (attempt == BEGIN_TRIES) throw SteamException(SteamException.Reason.UNREACHABLE, s.trail.note("auth: no answer"))
            }
            s.close()
        }
        error("not reached")
    }

    private fun run(block: suspend () -> Unit) {
        cancel()
        _problem.value = null
        _detail.value = null
        _step.value = Step.Starting
        job = scope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: SteamException) {
                fail(when (e.reason) {
                    SteamException.Reason.UNREACHABLE -> Problem.UNREACHABLE
                    SteamException.Reason.RATE_LIMITED -> Problem.RATE_LIMITED
                    else -> Problem.FAILED
                }, e.message)
            } catch (e: AuthenticationException) {
                fail(authProblem(e.result), "auth: ${e.result}")
            } catch (e: java.util.concurrent.ExecutionException) {
                val cause = e.cause as? AuthenticationException
                fail(authProblem(cause?.result), "auth: ${cause?.result ?: e.cause?.javaClass?.simpleName}")
            } catch (e: AsyncJobFailedException) {
                fail(Problem.UNREACHABLE, "auth: no answer")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(Problem.FAILED, e.javaClass.simpleName)
            } finally {
                session?.close()
                session = null
            }
        }
    }

    /**
     * Waits for the approval in the Steam app while the player can also type the app's code. Steam
     * is asked every [AuthSession.pollingInterval] seconds, for at most [APPROVAL_MS].
     */
    private suspend fun approveInApp(auth: CredentialsAuthSession, codeAllowed: Boolean): AuthPollResult {
        _step.value = Step.ApproveInApp(codeAllowed)
        pendingCode = CompletableDeferred()
        return waitForApproval(auth) { sendTypedCode(auth, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode, null) }
    }

    /**
     * Steam Guard by code only: from the Steam app ([email] null) or sent to [email]. The code
     * is sent when typed and Steam is asked every interval until it takes it; a wrong code asks again.
     */
    private suspend fun withCode(auth: CredentialsAuthSession, type: EAuthSessionGuardType, email: String?): AuthPollResult {
        _step.value = Step.Code(email, false)
        pendingCode = CompletableDeferred()
        return waitForApproval(auth) { sendTypedCode(auth, type, email) }
    }

    private suspend fun sendTypedCode(auth: CredentialsAuthSession, type: EAuthSessionGuardType, email: String?) {
        val typed = pendingCode?.takeIf { it.isCompleted } ?: return
        val code = typed.await()
        pendingCode = CompletableDeferred()
        try {
            auth.sendSteamGuardCode(code, type).await()
        } catch (e: AuthenticationException) {
            if (e.result != EResult.TwoFactorCodeMismatch && e.result != EResult.InvalidLoginAuthCode) throw e
            _step.value = Step.Code(email, true)
        }
    }

    /** Polls [auth] until Steam hands over the tokens; [between] runs after each unanswered poll. */
    private suspend fun waitForApproval(auth: AuthSession, between: suspend () -> Unit = {}): AuthPollResult {
        val everyMs = (auth.pollingInterval * 1000).toLong().coerceIn(1_000L, 10_000L)
        val until = System.currentTimeMillis() + APPROVAL_MS
        while (true) {
            auth.pollAuthSessionStatus().await()?.let { return it }
            if (System.currentTimeMillis() > until) throw AuthenticationException("No approval", EResult.Expired)
            // Wake early when a code is typed, so it's sent right away.
            val code = pendingCode
            if (code == null) delay(everyMs) else withTimeoutOrNull(everyMs) { code.await() }
            between()
        }
    }

    private fun authProblem(result: EResult?): Problem = when (result) {
        EResult.InvalidPassword, EResult.InvalidLoginAuthCode, EResult.TwoFactorCodeMismatch -> Problem.WRONG_PASSWORD
        EResult.Expired, EResult.FileNotFound -> Problem.EXPIRED
        EResult.AccessDenied -> Problem.DENIED
        EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle -> Problem.RATE_LIMITED
        EResult.ServiceUnavailable, EResult.TryAnotherCM, EResult.Timeout -> Problem.UNREACHABLE
        else -> Problem.FAILED
    }

    private fun fail(problem: Problem, detail: String?) {
        _detail.value = detail
        _problem.value = problem
        _step.value = Step.Idle
    }

    private suspend fun finish(first: SteamSession, result: AuthPollResult) {
        _step.value = Step.Finishing
        var s = first
        try {
            s.logOn(result.accountName, result.refreshToken)
        } catch (e: SteamException) {
            // The token is good; only the server dropped. Once more on another one.
            if (e.reason != SteamException.Reason.UNREACHABLE) throw e
            s.close()
            s = SteamSession().also { session = it }
            s.connect()
            s.logOn(result.accountName, result.refreshToken)
        }
        account.save(result.accountName, result.refreshToken, s.accountId, result.newGuardData)
        s.close()
        session = null
        val games = runCatching { account.refreshLibrary() }.getOrDefault(0)
        SteamLibraryWorker.schedule(account.context)
        _step.value = Step.Done(games)
    }

    private companion object {
        /** How long a sign-in waits for the approval in the Steam app. */
        const val APPROVAL_MS = 5 * 60_000L
        const val BEGIN_TRIES = 2
        val RETRY = setOf(EResult.TryAnotherCM, EResult.ServiceUnavailable, EResult.Busy, EResult.Timeout)
    }
}
