package io.github.kalasyan.recompa.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RommSecretsTest {
    @Test
    fun aConnectionMovesToTheSecretStoreWhole() {
        val c = RommConnection("http://192.168.1.5:8089", "rmm_secret", 7, "dev1", "joel", "5.5.2", 1234)
        val map = RommSecrets.toMap(c, "uuid-1")
        assertEquals("uuid-1", map["clientDeviceIdentifier"])
        assertEquals(c, RommSecrets.fromMap(map))
        // A pasted token: no id, no device, no user.
        val pasted = c.copy(tokenId = null, deviceId = null, username = null)
        assertEquals(pasted, RommSecrets.fromMap(RommSecrets.toMap(pasted, "uuid-1")))
        assertNull(RommSecrets.fromMap(map - "token"))
    }
}
