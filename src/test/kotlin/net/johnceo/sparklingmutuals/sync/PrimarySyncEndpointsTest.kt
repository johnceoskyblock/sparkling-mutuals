package net.johnceo.sparklingmutuals.sync

import java.net.URI
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PrimarySyncEndpointsTest {
    private fun endpoint(transport: PartySyncTransport, name: String): URI =
        PartySyncTransport::class.java.getDeclaredField(name).apply { isAccessible = true }.get(transport) as URI

    @Test fun `fresh primary uses our matching session and sync issuer`() {
        val transport = PartySyncTransport()
        assertEquals(URI("https://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/auth/uuid/session"), endpoint(transport, "authEndpoint"))
        assertEquals(URI("wss://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/sync"), endpoint(transport, "syncEndpoint"))
        assertFalse(transport.backup)
    }
    @Test fun `returning from independent backup restores the new primary pair`() {
        val transport = PartySyncTransport()
        transport.useBackup(URI("https://independent-backup.invalid"), "test-generation", "test-nonce")
        assertEquals(URI("https://independent-backup.invalid/v1/auth/uuid/session"), endpoint(transport, "authEndpoint"))
        assertTrue(transport.backup)
        transport.usePrimary()
        assertFalse(transport.backup)
        assertEquals("sm-safari-sync-primary.ethan-desnousse.workers.dev", endpoint(transport, "authEndpoint").host)
        assertEquals("sm-safari-sync-primary.ethan-desnousse.workers.dev", endpoint(transport, "syncEndpoint").host)
        transport.usePrimary()
        assertEquals("/v1/sync", endpoint(transport, "syncEndpoint").path)
    }
    @Test fun `injected primary endpoints survive fallback for local transport tests`() {
        val auth = URI("http://localhost:12345/auth")
        val sync = URI("ws://localhost:12345/sync")
        val transport = PartySyncTransport(auth, sync)
        transport.useBackup(URI("https://independent-backup.invalid"), "test-generation", "test-nonce")
        transport.usePrimary()
        assertEquals(auth, endpoint(transport, "authEndpoint"))
        assertEquals(sync, endpoint(transport, "syncEndpoint"))
    }
}
