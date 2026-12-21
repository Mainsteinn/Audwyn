package dev.mainstein.audwyn

import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Release114Test {
    @Test
    fun backupsFromBeforeTheRenameStillRestore() {
        val old = Backup.export(AppState()).replace("audwyn-settings", "tunelace-settings")
        assertNotNull(Backup.restore(old))
        assertNull(Backup.restore(old.replace("tunelace-settings", "something-else")))
    }
}
