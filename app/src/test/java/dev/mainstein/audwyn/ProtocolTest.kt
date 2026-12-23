package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.SamsungBuds
import dev.mainstein.audwyn.bt.SonyMdr
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun samsungFramesRoundTrip() {
        val model = SamsungBuds.modelFor("Galaxy Buds2 Pro")!!
        val buds = SamsungBuds(model)
        val frame = buds.encode(SamsungBuds.NOISE_CONTROLS, bytes(1))
        assertEquals(0xFD, frame.first().toInt() and 0xFF)
        assertEquals(0xDD, frame.last().toInt() and 0xFF)
        assertEquals(4, frame[1].toInt()) // id + 1 byte + crc
        // Status update: revision, L, R, coupled, main, placement, case, charging
        val status = buds.encode(SamsungBuds.STATUS_UPDATED, bytes(1, 80, 75, 1, 0, 0x11, 44, 0x01))
        val (_, s) = buds.receive(status, status.size, buds.initialState)
        assertEquals(80, s!!.left); assertEquals(75, s.right); assertEquals(44, s.case); assertTrue(s.caseCharging)
        // A corrupted CRC is rejected.
        val bad = status.copyOf().also { it[it.size - 2] = (it[it.size - 2] + 1).toByte() }
        assertNull(buds.receive(bad, bad.size, buds.initialState).second)
    }

    @Test fun samsungKnownCrc() {
        // From the Galaxy Buds+ protocol notes: id 0x61 with this payload carries CRC bytes 0x0F 0xF3 (swapped).
        val data = bytes(0x61, 0x02, 0x00, 0x4B, 0x5F, 0x01, 0x00, 0x00, 0x00, 0x01, 0x05, 0x00, 0x02, 0x00, 0x13)
        val crc = SamsungBuds.crc16(data, 0, data.size)
        assertEquals(0xF30F, crc)
    }

    @Test fun samsungModelsAndModes() {
        assertEquals(SamsungBuds.SPP_NEW, SamsungBuds.modelFor("Galaxy Buds3 Pro")!!.uuid)
        assertEquals(SamsungBuds.SPP_STANDARD, SamsungBuds.modelFor("Galaxy Buds Pro")!!.uuid)
        assertEquals(listOf(NoiseMode.OFF, NoiseMode.ANC), SamsungBuds(SamsungBuds.modelFor("Galaxy Buds Live")!!).initialState.noiseModes)
        assertNull(SamsungBuds.modelFor("WH-1000XM4"))
        assertTrue(Brands.candidates("Galaxy Buds FE", listOf(SamsungBuds.SPP_NEW)).first()() is SamsungBuds)
        // The service is Samsung's own, so earbuds that were given another name are still known by it.
        assertTrue(Brands.candidates("Alex", listOf(SamsungBuds.SPP_NEW)).single()() is SamsungBuds)
        assertTrue(Brands.candidates("Galaxy Buds Pro", listOf(SonyMdr.V2_UUID)).none { it() is SamsungBuds })
    }

    @Test fun sonyEscapingRoundTrips() {
        val payload = bytes(0x3C, 0x3D, 0x3E, 0x00)
        val frame = SonyMdr.pack(SonyMdr.DATA_MDR, 0, payload)
        assertEquals(0x3E, frame.first().toInt())
        assertEquals(0x3C, frame.last().toInt())
        assertTrue(frame.drop(1).dropLast(1).none { it.toInt() == 0x3C || it.toInt() == 0x3E })
        val body = SonyMdr.unescape(frame, 1, frame.size - 2)!!
        assertArrayEquals(payload, body.copyOfRange(6, 10))
    }

    @Test fun sonyV2ReadsBatteryAndNoiseAndAcks() {
        val sony = SonyMdr(v2 = true)
        val hello = sony.hello()
        assertEquals(1, hello.size) // one command in flight
        var state = sony.initialState
        // Device acks our first command (seq 1 next). What to ask for depends on its answer, which comes next.
        val ack = SonyMdr.pack(SonyMdr.ACK, 1, ByteArray(0))
        assertEquals(0, sony.receive(ack, ack.size, state).first.size)
        val version = SonyMdr.pack(SonyMdr.DATA_MDR, 1, bytes(0x01, 0, 3, 0, 0x30, 0x18, 0, 0))
        assertEquals(2, sony.receive(version, version.size, state).first.size) // ack and the first question
        // Left/right battery notification.
        val batt = SonyMdr.pack(SonyMdr.DATA_MDR, 0, bytes(0x25, 0x01, 70, 0, 65, 1))
        val (replies, s1) = sony.receive(batt, batt.size, state)
        assertEquals(1, replies.size) // ack
        state = s1!!
        assertEquals(70, state.left); assertEquals(65, state.right); assertTrue(state.rightCharging)
        // NC/ASM parameters: total effect on, mode NC.
        val nc = SonyMdr.pack(SonyMdr.DATA_MDR, 1, bytes(0x69, 0x17, 1, 1, 0, 0, 10))
        state = sony.receive(nc, nc.size, state).second!!
        assertEquals(NoiseMode.ANC, state.noise)
        assertEquals(3, state.noiseModes.size)
    }

    @Test fun sonyV2EchoesParametersWhenSwitching() {
        val sony = SonyMdr(v2 = true)
        sony.hello()
        val ack = SonyMdr.pack(SonyMdr.ACK, 1, ByteArray(0))
        val nc = SonyMdr.pack(SonyMdr.DATA_MDR, 0, bytes(0x69, 0x17, 1, 1, 0, 1, 14))
        var state = sony.receive(nc, nc.size, BrandState()).second!!
        // Drain the hello queue.
        repeat(10) { sony.receive(ack, ack.size, state) }
        val frames = sony.setNoise(NoiseMode.TRANSPARENCY, state)
        assertEquals(1, frames.size)
        val body = SonyMdr.unescape(frames[0], 1, frames[0].size - 2)!!
        assertArrayEquals(bytes(0x68, 0x17, 1, 1, 1, 1, 14), body.copyOfRange(6, 13))
    }

    @Test fun sonyRejectsBadChecksum() {
        val sony = SonyMdr(v2 = false)
        val frame = SonyMdr.pack(SonyMdr.DATA_MDR, 0, bytes(0x13, 0x01, 50, 0, 50, 0))
        frame[frame.size - 2] = (frame[frame.size - 2] + 1).toByte()
        val (replies, s) = sony.receive(frame, frame.size, BrandState())
        assertTrue(replies.isEmpty()); assertNull(s)
    }
}
