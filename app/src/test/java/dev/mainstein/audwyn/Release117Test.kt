package dev.mainstein.audwyn

import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.ListeningDay
import dev.mainstein.audwyn.data.ListeningMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Release117Test {
    @Test fun listeningAddsUpPerAppAndHeadset() {
        var days = emptyList<ListeningDay>()
        days = ListeningMath.add(days, 100, "a", "h1", 60)
        days = ListeningMath.add(days, 100, "a", "h2", 30)
        days = ListeningMath.add(days, 100, "b", "h1", 10)
        days = ListeningMath.add(days, 101, "a", "h1", 5)
        assertEquals(2, days.size)
        assertEquals(100L, days[0].total)
        assertEquals(listOf("a" to 95L, "b" to 10L), ListeningMath.byApp(days))
        assertEquals(listOf("h1" to 75L, "h2" to 30L), ListeningMath.byHeadset(days))
    }

    @Test fun listeningKeepsThirtyDaysAndIgnoresNonsense() {
        var days = emptyList<ListeningDay>()
        for (d in 0L until 40L) days = ListeningMath.add(days, d, "a", "h", 60)
        assertEquals(ListeningMath.KEEP_DAYS, days.size)
        assertEquals(10L, days.first().day)
        assertSame(days, ListeningMath.add(days, 39, "a", "h", 0))
        assertSame(days, ListeningMath.add(days, 39, "a", "h", -5))
        assertSame(days, ListeningMath.add(days, 39, "a", "h", ListeningMath.MAX_STEP + 1))
        assertSame(days, ListeningMath.add(days, 39, "", "h", 60))
    }

    @Test fun listeningCapsAppsPerDay() {
        var days = emptyList<ListeningDay>()
        for (i in 0 until ListeningMath.MAX_APPS + 10) days = ListeningMath.add(days, 1, "app$i", "h", (i + 1).toLong())
        assertEquals(ListeningMath.MAX_APPS, days.single().apps.size)
        assertTrue("app${ListeningMath.MAX_APPS + 9}" in days.single().apps)
    }

    @Test fun windowIsZeroFilledOldestFirst() {
        val days = listOf(ListeningDay(5, mapOf("a" to 10L)), ListeningDay(7, mapOf("a" to 20L)))
        val w = ListeningMath.window(days, 7, 4)
        assertEquals(listOf(4L, 5L, 6L, 7L), w.map { it.day })
        assertEquals(listOf(0L, 10L, 0L, 20L), w.map { it.total })
    }

    @Test fun dayStartsAtLocalMidnight() {
        val tz = java.util.TimeZone.getTimeZone("GMT+03:00")
        // 2026-12-21 22:30 UTC is already the 22nd in Istanbul.
        val millis = java.time.Instant.parse("2026-12-21T22:30:00Z").toEpochMilli()
        assertEquals(java.time.LocalDate.of(2026, 12, 22).toEpochDay(), ListeningMath.dayOf(millis, tz))
    }

    @Test fun backupNeverTurnsOnListeningTime() {
        val text = Backup.export(AppState(listeningTime = true, theme = 2))
        assertFalse(Backup.restore(text, AppState())!!.listeningTime)
        assertTrue(Backup.restore(text, AppState(listeningTime = true))!!.listeningTime)
        assertEquals(2, Backup.restore(text, AppState())!!.theme)
        val odd = Backup.export(AppState(theme = 9))
        assertEquals(2, Backup.restore(odd, AppState())!!.theme)
    }
}
