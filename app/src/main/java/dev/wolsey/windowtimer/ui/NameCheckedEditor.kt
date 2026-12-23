package dev.wolsey.windowtimer.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** An open add or edit dialog: [initial] is what's being edited (null when adding). */
data class Editing<T>(val initial: T?, val nameTaken: Boolean = false)

/**
 * The state of an add/edit dialog whose save can be refused because the name is taken, such
 * as a person, window type or crew. A save that works closes it; a refused one keeps it open
 * and says so. Made by a ViewModel, with its scope; the stores finish the saves themselves.
 */
class NameCheckedEditor<T>(
    private val scope: CoroutineScope,
    private val save: suspend (T) -> Boolean
) {
    private val _state = MutableStateFlow<Editing<T>?>(null)
    val state: StateFlow<Editing<T>?> = _state.asStateFlow()

    /** Opens the dialog to add a new one. */
    fun add() {
        _state.value = Editing(null)
    }

    /** Opens the dialog to edit [item]. */
    fun edit(item: T) {
        _state.value = Editing(item)
    }

    /** Closes the dialog without saving. */
    fun close() {
        _state.value = null
    }

    /** The name was changed, so a refusal about it no longer applies. */
    fun nameChanged() = _state.update { it?.copy(nameTaken = false) }

    /** Saves [item]. Closes the dialog, or keeps it open showing that the name is taken. */
    fun save(item: T) {
        scope.launch {
            if (save.invoke(item)) close() else _state.update { it?.copy(nameTaken = true) }
        }
    }
}
