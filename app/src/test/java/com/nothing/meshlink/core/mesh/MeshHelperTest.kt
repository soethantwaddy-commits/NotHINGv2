package com.nothing.meshlink.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MeshHelperTest {
    @Test
    fun wrapAndParsePreservePayloadSeparators() {
        val origin = UUID.randomUUID().toString()
        val destination = UUID.randomUUID().toString()
        val packet = MeshHelper.wrap("MSG|one|two|three", 4, origin, destination)
        val parsed = MeshHelper.parse(packet)

        assertNotNull(parsed)
        assertEquals("MESH", parsed!![0])
        assertEquals("4", parsed[2])
        assertEquals(origin, parsed[3])
        assertEquals(destination, parsed[4])
        assertEquals("MSG|one|two|three", parsed[5])
    }

    @Test
    fun wrapClampsTtlToProtocolBounds() {
        val high = MeshHelper.parse(MeshHelper.wrap("body", 99))
        val low = MeshHelper.parse(MeshHelper.wrap("body", -4))

        assertEquals("12", high!![2])
        assertEquals("0", low!![2])
    }

    @Test
    fun relayDecrementsTtlAndStopsAtOne() {
        val packet = MeshHelper.parse(MeshHelper.wrap("body", 3))!!
        val relayed = MeshHelper.parse(MeshHelper.relay(packet)!!)

        assertEquals("2", relayed!![2])
        val ttlOne = MeshHelper.parse(MeshHelper.wrap("body", 1))!!
        assertNull(MeshHelper.relay(ttlOne))
    }

    @Test
    fun parserRejectsInvalidHeadersAndOversizedPackets() {
        assertNull(MeshHelper.parse("NOTHING|bad"))
        assertNull(MeshHelper.parse("MESH|not-a-uuid|4|origin|destination|body"))
        assertNull(MeshHelper.parse("MESH|${UUID.randomUUID()}|13|origin|destination|body"))
        assertNull(MeshHelper.parse("x".repeat(70_000)))
    }

    @Test
    fun duplicatePacketIdsAreRejected() {
        val id = "test-${UUID.randomUUID()}"
        assertTrue(MeshHelper.fresh(id))
        assertFalse(MeshHelper.fresh(id))
    }
}
