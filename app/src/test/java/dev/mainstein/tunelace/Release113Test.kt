package dev.mainstein.tunelace

import dev.mainstein.tunelace.ui.UndoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Release113Test {
    @Test
    fun undoKeepsOnlyTheLatestActionAndRunsIt() {
        val undo = UndoState()
        var restored = ""
        undo.show("first") { restored = "first" }
        undo.show("second") { restored = "second" }
        val (text, action) = undo.current!!
        assertEquals("second", text)
        action()
        assertEquals("second", restored)
        undo.dismiss()
        assertNull(undo.current)
    }
}
