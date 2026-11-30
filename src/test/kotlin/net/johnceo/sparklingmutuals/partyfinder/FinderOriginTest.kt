package net.johnceo.sparklingmutuals.partyfinder

import java.net.URI
import net.johnceo.sparklingmutuals.sync.PartySyncTransport
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FinderOriginTest {
    @Test fun `finder uses the owned primary and an independent service path`() {
        val transport = PartySyncTransport()
        val field = transport.javaClass.getDeclaredField("authEndpoint").apply { isAccessible = true }
        val primary = field.get(transport) as URI
        assertEquals(primary.host, URI(FinderTransport.ORIGIN).host)
        assertEquals("https", URI(FinderTransport.ORIGIN).scheme)
        assertEquals("/v1/party-finder", FinderTransport.PREFIX)
        assertNotEquals("sm-safari-sync-backup.ethan-desnousse.workers.dev", URI(FinderTransport.ORIGIN).host)
    }
}
