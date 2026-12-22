package dev.mainstein.audwyn

import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.WhatsNew
import dev.mainstein.audwyn.data.WhatsNew.Notice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Release115Test {
    private val now = BuildConfig.VERSION_CODE

    /** Releases with new features since [seen] open with their tour; otherwise the list of changes. */
    private fun expected(seen: Int) = if (WhatsNew.since(seen, now).any { it.features.isNotEmpty() }) Notice.FEATURES else Notice.LOG

    @Test fun freshInstallShowsTheDisclaimerAndThenTheView() {
        val fresh = AppState()
        assertEquals(Notice.DISCLAIMER, WhatsNew.pending(fresh, now))
        assertEquals(Notice.VIEW, WhatsNew.pending(WhatsNew.accept(fresh, now), now))
    }

    @Test fun earlierUsersSeeWhatChangedAfterTheDisclaimer() {
        val accepted = WhatsNew.accept(AppState(onboarded = true), now)
        assertEquals(expected(accepted.seenVersion), WhatsNew.pending(accepted, now))
        assertEquals(listOf(now), WhatsNew.since(accepted.seenVersion, now).map { it.code })
    }

    @Test fun updatesShowTheirChangesOnce() {
        val seen = AppState(disclaimerAccepted = true, seenVersion = 11400)
        assertEquals(expected(seen.seenVersion), WhatsNew.pending(seen, now))
        assertNull(WhatsNew.pending(seen.copy(seenVersion = now), now))
        assertTrue(WhatsNew.tour.isNotEmpty())
    }

    @Test fun everyVersionHasItsNotes() {
        assertEquals(now, WhatsNew.releases.first().code)
        assertEquals(BuildConfig.VERSION_NAME, WhatsNew.releases.first().name)
        assertEquals(WhatsNew.releases.sortedByDescending { it.code }, WhatsNew.releases)
    }

    @Test fun backupsKeepTheNoticeState() {
        val s = AppState(disclaimerAccepted = true, seenVersion = 11500)
        val back = Backup.restore(Backup.export(s))!!
        assertTrue(back.disclaimerAccepted)
        assertEquals(11500, back.seenVersion)
    }

    @Test fun anOlderBackupDoesNotBringTheNoticesBack() {
        val old = Backup.export(AppState(onboarded = true))
        val here = AppState(disclaimerAccepted = true, seenVersion = now)
        val back = Backup.restore(old, here)!!
        assertTrue(back.disclaimerAccepted)
        assertEquals(now, back.seenVersion)
        assertTrue(WhatsNew.pending(back, now) == null)
    }
}
