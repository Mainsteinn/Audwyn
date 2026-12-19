package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.QualcommGaia
import dev.mainstein.tunelace.bt.SamsungBuds
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtrasTest {
    @Test fun galaxyBudsControls() {
        val pro = SamsungBuds(SamsungBuds.modelFor("Galaxy Buds2 Pro")!!)
        val s = pro.initialState
        assertEquals(listOf("find", "eq"), s.extras.map { it.id })
        assertArrayEquals(pro.encode(160, byteArrayOf()), pro.setExtra("find", 1, s).single())
        assertArrayEquals(pro.encode(161, byteArrayOf()), pro.setExtra("find", 0, s).single())
        assertArrayEquals(pro.encode(134, byteArrayOf(3)), pro.setExtra("eq", 3, s).single())
        assertTrue(pro.setExtra("eq", 9, s).isEmpty())
        assertTrue(pro.setExtra("lock", 1, s).isEmpty())

        val old = SamsungBuds(SamsungBuds.modelFor("Galaxy Buds (1234)")!!)
        val o = old.initialState
        assertTrue(o.extras.any { it.id == "lock" })
        assertArrayEquals(old.encode(134, byteArrayOf(1, 6)), old.setExtra("eq", 2, o).single())
        assertArrayEquals(old.encode(134, byteArrayOf(0, 5)), old.setExtra("eq", 0, o).single())
        assertArrayEquals(old.encode(144, byteArrayOf(1)), old.setExtra("lock", 1, o).single())
    }

    @Test fun gaiaAncTypes() {
        val g = QualcommGaia()
        var s = BrandState()
        fun feed(f: ByteArray) { g.receive(f, f.size, s).second?.let { s = it } }
        feed(QualcommGaia.frame(32, 3, byteArrayOf(4), QualcommGaia.T_RESPONSE))
        assertEquals(NoiseMode.ANC, s.noise)
        val x = s.extras.single()
        assertEquals(1, x.value) // adaptive
        val frames = g.setExtra("anc_type", 2, s)
        assertArrayEquals(QualcommGaia.frame(32, 4, 3), frames[0])
        assertTrue(g.setExtra("anc_type", 7, s).isEmpty())
        // Curation firmware has no types.
        val c = QualcommGaia()
        var cs = BrandState()
        c.receive(QualcommGaia.frame(8, 3, byteArrayOf(1), QualcommGaia.T_RESPONSE), 9, cs).second?.let { cs = it }
        assertTrue(cs.extras.isEmpty())
    }

    @Test fun stateKeepsChosenValue() {
        val s = BrandState(extras = listOf(dev.mainstein.tunelace.bt.Extra("a", "A", dev.mainstein.tunelace.bt.Extra.Kind.TOGGLE)))
        assertEquals(1, s.withExtra("a", 1).extras.single().value)
        assertEquals(null, s.withExtra("b", 1).extras.single().value)
    }
}
