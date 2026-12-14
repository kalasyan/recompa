package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.romm.DeviceInitRequest
import io.github.kalasyan.recompa.core.romm.DevicePairing
import io.github.kalasyan.recompa.core.romm.OkHttpRommApi
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.RommToken
import io.github.kalasyan.recompa.core.romm.RommUrl
import io.github.kalasyan.recompa.core.romm.RommVersion
import io.github.kalasyan.recompa.core.romm.TokenCipher
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RommTest {
    private val server = MockWebServer().apply { start() }
    private val base = server.url("/").toString().trimEnd('/')
    private val api = OkHttpRommApi(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())

    @AfterTest
    fun stop() = server.shutdown()

    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body)
        .setHeader("Content-Type", "application/json")

    @Test
    fun urlsAreCleanedAndCheckedForPrivateHosts() {
        assertEquals("http://192.168.1.10:8080", RommUrl.normalize(" 192.168.1.10:8080/ "))
        assertEquals("https://romm.example.com/romm", RommUrl.normalize("https://ROMM.example.com/romm/"))
        assertNull(RommUrl.normalize("http://joel:secret@romm.lan"))
        assertNull(RommUrl.normalize("http://romm.lan/#x"))
        assertNull(RommUrl.normalize("ftp://romm.lan"))
        assertNull(RommUrl.normalize(""))
        for (url in listOf("http://10.0.0.2", "http://172.20.1.1", "http://192.168.0.5", "http://127.0.0.1",
            "http://100.95.209.77", "http://nas.local", "http://romm.lan", "http://x.home.arpa", "http://odin.tail1.ts.net",
            "http://nas", "http://[fd12::1]", "http://[fe80::1]")) {
            assertTrue(RommUrl.isPrivate(url), url)
        }
        for (url in listOf("http://romm.example.com", "http://8.8.8.8", "http://172.32.0.1", "http://100.128.0.1", "http://[2001:db8::1]")) {
            assertFalse(RommUrl.isPrivate(url), url)
        }
        assertEquals("ABCD1234", RommUrl.normalizePairCode(" abcd-12 34"))
        assertTrue(RommUrl.looksLikeToken("rmm_abcdefgh123"))
        assertFalse(RommUrl.looksLikeToken("abcdefgh123"))
    }

    @Test
    fun versions() {
        assertEquals(RommVersion(5, 5, 2), RommVersion.parse("5.5.2"))
        assertEquals(RommVersion(5, 4, 0), RommVersion.parse("v5.4"))
        assertEquals(RommVersion(5, 5, 0), RommVersion.parse("5.5.0-beta.1"))
        assertTrue(RommVersion.parse("development")!!.hasDeviceFlow)
        assertNull(RommVersion.parse("hello"))
        assertFalse(RommVersion.parse("4.9.9")!!.supported)
        val v53 = RommVersion.parse("5.3.1")!!
        assertTrue(v53.supported && !v53.hasDeviceFlow && !v53.canSelfRevoke)
        assertTrue(RommVersion.parse("5.5.0")!!.canSelfRevoke)
    }

    @Test
    fun heartbeatTellsRommAndItsVersion() {
        server.enqueue(json(200, """{"SYSTEM": {"VERSION": "5.5.2", "SHOW_SETUP_WIZARD": false}}"""))
        assertEquals(RommResult.Ok(RommVersion(5, 5, 2)), api.heartbeat(base))
        server.enqueue(json(200, """{"SYSTEM": {"VERSION": "4.8.0"}}"""))
        assertIs<RommResult.TooOld>(api.heartbeat(base))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>router</html>"))
        assertEquals(RommResult.NotRomm, api.heartbeat(base))
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(RommResult.NotRomm, api.heartbeat(base))
        assertEquals(RommResult.Unreachable, api.heartbeat("http://127.0.0.1:1"))
        assertEquals("/api/heartbeat", server.takeRequest().path)
    }

    @Test
    fun deviceFlowInitAndPollUntilApproved() {
        server.enqueue(json(201, """{"device_code": "dc", "user_code": "ABCD-1234", "verification_path": "/device",
            "verification_path_complete": "/device?code=ABCD-1234", "expires_in": 600, "interval": 5}"""))
        val init = api.deviceInit(base, DeviceInitRequest(clientDeviceIdentifier = "uuid", name = "Recompa (Thor)", clientVersion = "0.7"))
        assertIs<RommResult.Ok<*>>(init)
        val request = server.takeRequest()
        assertEquals("/api/auth/device/init", request.path)
        val sent = request.body.readUtf8()
        assertTrue(""""requested_scopes":["roms.read","platforms.read","me.read"]""" in sent && """"client":"recompa"""" in sent)

        server.enqueue(json(400, """{"detail": "authorization_pending"}"""))
        server.enqueue(json(400, """{"detail": "slow_down"}"""))
        server.enqueue(json(200, """{"id": 7, "access_token": "rmm_secret", "device_id": "d1", "scopes": ["roms.read"]}"""))
        val pairing = DevicePairing(interval = 5, expiresInSeconds = 600, startedAtMs = 0)
        assertEquals(DevicePairing.Next.Wait(5), pairing.next(api.devicePoll(base, "dc"), 1000))
        assertEquals(DevicePairing.Next.Wait(10), pairing.next(api.devicePoll(base, "dc"), 6000))
        val done = pairing.next(api.devicePoll(base, "dc"), 16000)
        assertIs<DevicePairing.Next.Done>(done)
        assertEquals("rmm_secret", done.token.token)
        assertEquals(7L, done.token.id)
    }

    @Test
    fun deviceFlowDeniedOrExpired() {
        server.enqueue(json(400, """{"detail": "access_denied"}"""))
        server.enqueue(json(400, """{"detail": "expired_token"}"""))
        val pairing = DevicePairing(interval = 5, expiresInSeconds = 600, startedAtMs = 0)
        assertEquals(DevicePairing.Next.Stop(RommResult.Denied), pairing.next(api.devicePoll(base, "dc"), 1000))
        assertEquals(DevicePairing.Next.Stop(RommResult.Expired), pairing.next(api.devicePoll(base, "dc"), 2000))
        // Out of time even while still pending.
        assertEquals(DevicePairing.Next.Stop(RommResult.Expired), pairing.next(RommResult.Pending, 600_000))
        assertEquals(0, pairing.secondsLeft(700_000))
    }

    @Test
    fun pairingCodeExchange() {
        server.enqueue(json(200, """{"id": 3, "raw_token": "rmm_paired", "scopes": ["roms.read"], "expires_at": null}"""))
        val ok = api.exchange(base, "abcd 1234")
        assertEquals(RommResult.Ok(RommToken(id = 3, rawToken = "rmm_paired", scopes = listOf("roms.read"))), ok)
        assertTrue(""""code":"ABCD1234"""" in server.takeRequest().body.readUtf8())
        server.enqueue(json(404, """{"detail": "Not found"}"""))
        assertEquals(RommResult.Expired, api.exchange(base, "ZZZZ"))
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals(RommResult.RateLimited, api.exchange(base, "ZZZZ"))
    }

    @Test
    fun meAndPlatformsSendTheTokenAndRevoke() {
        server.enqueue(json(200, """{"id": 1, "username": "joel", "role": "admin"}"""))
        assertEquals("joel", (api.me(base, "rmm_t") as RommResult.Ok).value.username)
        assertEquals("Bearer rmm_t", server.takeRequest().getHeader("Authorization"))
        server.enqueue(json(403, """{"detail": "Forbidden"}"""))
        assertEquals(RommResult.Forbidden, api.me(base, "rmm_t"))
        server.takeRequest()
        server.enqueue(json(200, """[{"id": 4, "slug": "n64", "fs_slug": "n64", "name": "Nintendo 64", "rom_count": 12}]"""))
        val platforms = (api.platforms(base, "rmm_t") as RommResult.Ok).value
        assertEquals("n64", platforms.single().slug)
        assertEquals(12, platforms.single().romCount)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(RommResult.Ok(Unit), api.revoke(base, "rmm_t", 3))
        val revoke = server.takeRequest()
        assertEquals("DELETE", revoke.method)
        assertEquals("/api/client-tokens/3", revoke.path)
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(RommResult.Forbidden, api.revoke(base, "rmm_t", 3))
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(RommResult.Unauthorized, api.me(base, "bad"))
    }

    @Test
    fun theTokenIsSealedAndOnlyItsKeyOpensIt() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = TokenCipher.seal(key, "rmm_secret")
        assertFalse("rmm_secret" in sealed)
        assertFalse(sealed == TokenCipher.seal(key, "rmm_secret"))   // a fresh IV every time
        assertEquals("rmm_secret", TokenCipher.open(key, sealed))
        assertNull(TokenCipher.open(other, sealed))
        assertNull(TokenCipher.open(key, "not base64!"))
        assertNull(TokenCipher.open(key, "AAAA"))
    }
}
