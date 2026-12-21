package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.store.outlivingCaller
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test

/** Saves run in the app-wide scope, so closing the screen that started one can't stop it. */
class OutlivingCallerTest {
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = app.cancel()

    @Test
    fun workCarriesOnAfterTheCallerIsCancelled() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()

        // Like a screen's scope: the save starts, then the screen closes mid-save.
        val screen = launch {
            outlivingCaller(app) {
                started.complete(Unit)
                release.await()
                finished.complete(Unit)
            }
        }
        started.await()
        screen.cancelAndJoin()
        assertTrue(screen.isCancelled)

        release.complete(Unit)
        withTimeout(5_000) { finished.await() }
        assertTrue(finished.isCompleted)
    }

    @Test
    fun callerGetsTheResult() = runBlocking {
        assertEquals(false, outlivingCaller(app) { false })
    }

    @Test
    fun callerGetsTheFailure() = runBlocking {
        val failure = runCatching {
            outlivingCaller<Unit>(app) { throw IllegalStateException("disk full") }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        // One failed save doesn't stop the app-wide scope taking more.
        assertEquals(1, outlivingCaller(app) { 1 })
    }
}
