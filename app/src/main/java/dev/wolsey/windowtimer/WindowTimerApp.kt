package dev.wolsey.windowtimer

import android.app.Application
import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.sync.SyncAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The application, holding the app-wide coroutine scope. */
class WindowTimerApp : Application() {
    /**
     * For work that has to finish even when the screen that started it closes, such as a
     * save. It lives as long as the app's process, and one failure doesn't stop the rest.
     * Stores use it through [dev.wolsey.windowtimer.data.store.outlivingCaller].
     */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        SyncAccount.load(this)
        dev.wolsey.windowtimer.timer.Invites.load(this)
        Sync.watchChanges(this, scope)
    }
}
