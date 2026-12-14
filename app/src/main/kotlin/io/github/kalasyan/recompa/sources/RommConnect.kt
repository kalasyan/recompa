package io.github.kalasyan.recompa.sources

import android.os.Build
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.core.romm.DeviceInit
import io.github.kalasyan.recompa.core.romm.DeviceInitRequest
import io.github.kalasyan.recompa.core.romm.DevicePairing
import io.github.kalasyan.recompa.core.romm.RommApi
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.RommToken
import io.github.kalasyan.recompa.core.romm.RommUrl
import io.github.kalasyan.recompa.core.romm.RommVersion
import io.github.kalasyan.recompa.data.RommAccount
import io.github.kalasyan.recompa.data.RommConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connecting Recompa to the player's RomM server, step by step: check the address, then pair by QR
 * (RomM 5.4+), with a pairing code, or with a pasted token. Recompa never asks for the password.
 */
class RommConnect(private val account: RommAccount, private val api: RommApi, private val scope: CoroutineScope) {
    sealed interface Step {
        data object EnterUrl : Step
        data object Checking : Step

        /** http:// to a host on the internet: the token would travel in the clear. */
        data class CleartextWarning(val url: String) : Step

        /** The address answered as RomM [version]: choose how to pair. */
        data class Pair(val url: String, val version: RommVersion, val mode: PairMode, val qr: Qr? = null) : Step
        data object Finishing : Step
        data object Connected : Step
    }

    enum class PairMode { QR, CODE, TOKEN }

    /** The device flow under way: what the QR says, the code to type, and the time left. */
    data class Qr(val link: String, val userCode: String, val secondsLeft: Int)

    /** What went wrong last, for a message under the step. */
    sealed interface Problem {
        data class Unreachable(val host: String) : Problem
        data object Certificate : Problem
        data object NotRomm : Problem
        data class TooOld(val version: String) : Problem
        data object BadUrl : Problem
        data object CodeExpired : Problem
        data object Denied : Problem
        data object TooManyTries : Problem
        data object BadToken : Problem
        data object Failed : Problem
    }

    private val _step = MutableStateFlow<Step>(if (account.connection.value != null) Step.Connected else Step.EnterUrl)
    val step: StateFlow<Step> = _step.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem.asStateFlow()
    private var polling: Job? = null

    fun check(input: String, acceptCleartext: Boolean = false) {
        val url = RommUrl.normalize(input) ?: run { _problem.value = Problem.BadUrl; return }
        if (!acceptCleartext && RommUrl.isCleartext(url) && !RommUrl.isPrivate(url)) {
            _problem.value = null
            _step.value = Step.CleartextWarning(url)
            return
        }
        _problem.value = null
        _step.value = Step.Checking
        scope.launch {
            when (val beat = withContext(Dispatchers.IO) { api.heartbeat(url) }) {
                is RommResult.Ok -> choose(url, beat.value, if (beat.value.hasDeviceFlow) PairMode.QR else PairMode.CODE)
                else -> fail(beat, url)
            }
        }
    }

    fun choose(url: String, version: RommVersion, mode: PairMode) {
        polling?.cancel()
        _problem.value = null
        _step.value = Step.Pair(url, version, mode)
        if (mode == PairMode.QR) startDeviceFlow(url, version)
    }

    fun pairWithCode(url: String, version: RommVersion, code: String) {
        if (RommUrl.normalizePairCode(code).isEmpty()) return
        _problem.value = null
        _step.value = Step.Finishing
        scope.launch {
            when (val result = withContext(Dispatchers.IO) { api.exchange(url, code) }) {
                is RommResult.Ok -> finish(url, version, result.value)
                RommResult.Expired -> { _problem.value = Problem.CodeExpired; _step.value = Step.Pair(url, version, PairMode.CODE) }
                RommResult.RateLimited -> { _problem.value = Problem.TooManyTries; _step.value = Step.Pair(url, version, PairMode.CODE) }
                else -> { fail(result, url); _step.value = Step.Pair(url, version, PairMode.CODE) }
            }
        }
    }

    fun pairWithToken(url: String, version: RommVersion, token: String) {
        val value = token.trim()
        if (!RommUrl.looksLikeToken(value)) { _problem.value = Problem.BadToken; return }
        _problem.value = null
        _step.value = Step.Finishing
        scope.launch { finish(url, version, RommToken(rawToken = value)) }
    }

    fun back() {
        polling?.cancel()
        _problem.value = null
        _step.value = if (account.connection.value != null) Step.Connected else Step.EnterUrl
    }

    /** Back to the start after disconnecting. */
    fun reset() {
        polling?.cancel()
        _problem.value = null
        _step.value = Step.EnterUrl
    }

    private fun startDeviceFlow(url: String, version: RommVersion) {
        polling = scope.launch {
            val request = DeviceInitRequest(
                clientDeviceIdentifier = account.clientDeviceIdentifier(),
                name = "Recompa (${Build.MODEL})",
                clientVersion = BuildConfig.VERSION_NAME,
            )
            val init: DeviceInit = when (val r = withContext(Dispatchers.IO) { api.deviceInit(url, request) }) {
                is RommResult.Ok -> r.value
                else -> {
                    // No device flow after all: the code is the way.
                    fail(r, url)
                    _step.value = Step.Pair(url, version, PairMode.CODE)
                    return@launch
                }
            }
            val started = System.currentTimeMillis()
            val pairing = DevicePairing(init.interval, init.expiresIn, started)
            val link = url + (init.verificationPathComplete ?: init.verificationPath ?: "")
            while (isActive) {
                _step.value = Step.Pair(url, version, PairMode.QR, Qr(link, init.userCode, pairing.secondsLeft(System.currentTimeMillis())))
                val waitFor = pairing.intervalSeconds
                // Count the time down every second while waiting.
                repeat(waitFor) {
                    delay(1000)
                    _step.value = Step.Pair(url, version, PairMode.QR, Qr(link, init.userCode, pairing.secondsLeft(System.currentTimeMillis())))
                }
                val answer = withContext(Dispatchers.IO) { api.devicePoll(url, init.deviceCode) }
                when (val next = pairing.next(answer, System.currentTimeMillis())) {
                    is DevicePairing.Next.Wait -> Unit
                    is DevicePairing.Next.Done -> { finish(url, version, next.token); return@launch }
                    is DevicePairing.Next.Stop -> {
                        _problem.value = when (next.why) {
                            RommResult.Denied -> Problem.Denied
                            RommResult.Expired -> Problem.CodeExpired
                            else -> Problem.Failed
                        }
                        _step.value = Step.Pair(url, version, PairMode.QR)
                        return@launch
                    }
                }
            }
        }
    }

    private suspend fun finish(url: String, version: RommVersion, token: RommToken) {
        val raw = token.token ?: run { _problem.value = Problem.Failed; return }
        _step.value = Step.Finishing
        val username = withContext(Dispatchers.IO) {
            when (val me = api.me(url, raw)) {
                is RommResult.Ok -> me.value.username ?: ""
                // A token without me.read: still fine if it can read the platforms.
                RommResult.Forbidden -> if (api.platforms(url, raw) is RommResult.Ok) "" else null
                else -> null
            }
        }
        if (username == null) {
            _problem.value = Problem.BadToken
            _step.value = Step.Pair(url, version, if (token.accessToken != null) PairMode.QR else PairMode.TOKEN)
            return
        }
        account.save(
            RommConnection(url, raw, token.id, token.deviceId, username.ifEmpty { null }, version.toString(), System.currentTimeMillis()),
        )
        _step.value = Step.Connected
    }

    private fun fail(result: RommResult<*>, url: String) {
        _problem.value = when (result) {
            RommResult.Unreachable -> Problem.Unreachable(RommUrl.host(url))
            RommResult.BadCertificate -> Problem.Certificate
            RommResult.NotRomm -> Problem.NotRomm
            is RommResult.TooOld -> Problem.TooOld(result.version.toString())
            RommResult.Unauthorized, RommResult.Forbidden -> Problem.BadToken
            RommResult.RateLimited -> Problem.TooManyTries
            else -> Problem.Failed
        }
        if (_step.value == Step.Checking) _step.value = Step.EnterUrl
    }

    /** Checks the saved connection: whether its token still works. */
    suspend fun test(): Boolean = withContext(Dispatchers.IO) {
        val c = account.connection.value ?: return@withContext false
        api.heartbeat(c.url) is RommResult.Ok &&
            (api.me(c.url, c.token).let { it is RommResult.Ok || (it == RommResult.Forbidden && api.platforms(c.url, c.token) is RommResult.Ok) })
    }
}
