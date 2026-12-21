package dev.wolsey.windowtimer.ui

import android.content.Context
import android.widget.Toast
import dev.wolsey.windowtimer.WindowTimerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs [save] and then shows [message] as a toast, both in the app-wide scope. A toast
 * doesn't belong to a screen, so it still appears if the screen that started the save
 * closes first. Use this, not a screen's own scope, for a save that ends in a toast.
 */
fun Context.saveThenToast(message: String, save: suspend () -> Unit) {
    val app = applicationContext as WindowTimerApp
    app.scope.launch {
        save()
        withContext(Dispatchers.Main) {
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Like [saveThenToast], for a save whose message depends on how it went: [messageFor] picks
 * the toast from the result, or null for none. The caller gets the result if it's still
 * waiting, to update its own screen; the save and its toast finish either way.
 */
suspend fun <T> Context.saveThenToast(
    messageFor: (T) -> String?,
    length: Int = Toast.LENGTH_SHORT,
    save: suspend () -> T
): T {
    val app = applicationContext as WindowTimerApp
    return app.scope.async {
        val result = save()
        messageFor(result)?.let { message ->
            withContext(Dispatchers.Main) { Toast.makeText(app, message, length).show() }
        }
        result
    }.await()
}
