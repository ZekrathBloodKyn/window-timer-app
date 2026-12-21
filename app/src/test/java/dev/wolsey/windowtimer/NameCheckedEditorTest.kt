package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.ui.Editing
import dev.wolsey.windowtimer.ui.NameCheckedEditor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The add/edit dialogs whose save is refused when the name is taken. */
class NameCheckedEditorTest {
    private val taken = setOf("Sam")
    private val saved = mutableListOf<String>()

    // Unconfined runs each save straight away, so the state can be checked right after.
    private val editor = NameCheckedEditor<String>(CoroutineScope(Dispatchers.Unconfined)) { name ->
        (name !in taken).also { if (it) saved += name }
    }

    @Test
    fun aSaveThatWorksClosesTheDialog() {
        editor.add()
        assertEquals(Editing<String>(null), editor.state.value)
        editor.save("Alex")
        assertNull(editor.state.value)
        assertEquals(listOf("Alex"), saved)
    }

    @Test
    fun aTakenNameKeepsItOpenUntilTheNameChanges() {
        editor.edit("Pat")
        editor.save("Sam")
        assertEquals(Editing("Pat", nameTaken = true), editor.state.value)
        editor.nameChanged()
        assertEquals(Editing("Pat", nameTaken = false), editor.state.value)
        assertEquals(emptyList<String>(), saved)
    }

    @Test
    fun closingForgetsTheDialog() {
        editor.edit("Pat")
        editor.close()
        assertNull(editor.state.value)
        editor.nameChanged()   // nothing open, nothing to change
        assertNull(editor.state.value)
    }
}
