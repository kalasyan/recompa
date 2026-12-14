package io.github.kalasyan.recompa.data

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RommHttpTest {
    @Test
    fun theTokenDoesNotFollowARedirectToAnotherHost() {
        val other = MockWebServer().apply { start() }
        val romm = MockWebServer().apply { start() }
        try {
            // Another host: the same machine by another name, as far as OkHttp can tell.
            val elsewhere = other.url("/x").newBuilder().host("localhost").build()
            romm.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere.toString()))
            other.enqueue(MockResponse().setBody("ok"))
            val client = RommHttp.newClient("Recompa/test (Android 35)")
            val request = Request.Builder().url(romm.url("/api/platforms").newBuilder().host("127.0.0.1").build())
                .header("Authorization", "Bearer rmm_secret").build()
            client.newCall(request).execute().use { assertEquals("ok", it.body?.string()) }
            val first = romm.takeRequest()
            assertEquals("Bearer rmm_secret", first.getHeader("Authorization"))
            assertEquals("Recompa/test (Android 35)", first.getHeader("User-Agent"))
            assertNull(other.takeRequest().getHeader("Authorization"))
        } finally {
            other.shutdown()
            romm.shutdown()
        }
    }
}
