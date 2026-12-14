package io.github.kalasyan.recompa.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthPollResult
import `in`.dragonbra.javasteam.steam.authentication.IChallengeUrlChanged
import `in`.dragonbra.javasteam.steam.authentication.AuthenticationException
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import kotlinx.coroutines.launch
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

        /** Approve the sign-in in the Steam app on the phone. */
        data object ApproveInApp : Step
        data object Finishing : Step
        data class Done(val games: Int) : Step
    }

    enum class Problem { UNREACHABLE, DENIED, EXPIRED, WRONG_PASSWORD, RATE_LIMITED, FAILED }

    private val _step = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = _step.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem.asStateFlow()
    private var job: Job? = null
    private var session: SteamSession? = null
    private var pendingCode: CompletableDeferred<String>? = null

    fun startQr() = run {
        val s = SteamSession().also { session = it }
        s.connect()
        val qr = s.beginQr(account.deviceName)
        _step.value = Step.Qr(qr.challengeUrl)
        qr.challengeUrlChanged = IChallengeUrlChanged { changed -> changed?.challengeUrl?.let { _step.value = Step.Qr(it) } }
        finish(s, qr.pollingWaitForResult().await())
    }

    fun showCredentials() {
        cancel()
        _problem.value = null
        _step.value = Step.Credentials
    }

    fun startCredentials(name: String, password: String) = run {
        val s = SteamSession().also { session = it }
        s.connect()
        val auth = s.beginCredentials(name.trim(), password, account.guardData(), account.deviceName, authenticator)
        _step.value = Step.Finishing
        finish(s, auth.pollingWaitForResult().await())
    }

    /** The code the player typed for Steam Guard. */
    fun submitCode(code: String) {
        pendingCode?.complete(code.trim())
        _step.value = Step.Finishing
    }

    fun cancel() {
        job?.cancel()
        session?.close()
        session = null
        pendingCode?.cancel()
        _step.value = Step.Idle
    }

    private val authenticator = object : IAuthenticator {
        override fun getDeviceCode(previousCodeWasIncorrect: Boolean): CompletableFuture<String> = askCode(null, previousCodeWasIncorrect)
        override fun getEmailCode(email: String?, previousCodeWasIncorrect: Boolean): CompletableFuture<String> =
            askCode(email ?: "", previousCodeWasIncorrect)
        override fun acceptDeviceConfirmation(): CompletableFuture<Boolean> {
            _step.value = Step.ApproveInApp
            return CompletableFuture.completedFuture(true)
        }
    }

    private fun askCode(email: String?, wrong: Boolean): CompletableFuture<String> {
        val d = CompletableDeferred<String>().also { pendingCode = it }
        _step.value = Step.Code(email, wrong)
        return scope.future { d.await() }
    }

    private fun run(block: suspend () -> Unit) {
        cancel()
        _problem.value = null
        _step.value = Step.Starting
        job = scope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: SteamException) {
                fail(when (e.reason) {
                    SteamException.Reason.UNREACHABLE -> Problem.UNREACHABLE
                    SteamException.Reason.RATE_LIMITED -> Problem.RATE_LIMITED
                    else -> Problem.FAILED
                })
            } catch (e: AuthenticationException) {
                fail(authProblem(e.result))
            } catch (e: java.util.concurrent.ExecutionException) {
                fail(authProblem((e.cause as? AuthenticationException)?.result))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(Problem.FAILED)
            } finally {
                session?.close()
                session = null
            }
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

    private fun fail(problem: Problem) {
        _problem.value = problem
        _step.value = Step.Idle
    }

    private suspend fun finish(s: SteamSession, result: AuthPollResult) {
        _step.value = Step.Finishing
        s.logOn(result.accountName, result.refreshToken)
        account.save(result.accountName, result.refreshToken, s.accountId, result.newGuardData)
        s.close()
        session = null
        val games = runCatching { account.refreshLibrary() }.getOrDefault(0)
        SteamLibraryWorker.schedule(account.context)
        _step.value = Step.Done(games)
    }
}
