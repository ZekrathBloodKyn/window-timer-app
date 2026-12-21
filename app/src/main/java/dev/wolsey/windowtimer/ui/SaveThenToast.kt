package dev.wolsey.windowtimer.ui

import android.content.Context
import android.widget.Toast
import dev.wolsey.windowtimer.WindowTimerApp
import kotlinx.coroutines.Dispatchers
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
