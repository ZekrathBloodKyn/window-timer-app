package dev.wolsey.windowtimer

import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.sync.SyncAccount
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Signs in and syncs the data already on this device, as someone would the first time they
 * sign in with data they've been keeping: until nothing is left to send and nothing was
 * refused. Then reports how many of each record the device has, for the caller to compare
 * with the server and other devices. Nothing is cleared or made up.
 *
 * Skipped unless given `server`, `email` and `password`, for example by
 * `am instrument -e class dev.wolsey.windowtimer.ExistingDataSyncTest -e server ... `.
 */
@RunWith(AndroidJUnit4::class)
class ExistingDataSyncTest {

    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun signInAndSyncWhatsHere() = runBlocking {
        val server = args.getString("server")
        assumeTrue("Needs server, email and password", server != null && args.getString("email") != null)
        report("before", counts())
        val started = System.currentTimeMillis()
        assertNull(Sync.signIn(context, listOf(server!!), args.getString("email")!!, args.getString("password")!!))
        val db = AppDatabase.get(context)
        // A first sync can take a few rounds: it pages through what's there and sends in batches.
        val until = started + TIMEOUT_MS
        do {
            assertEquals(Sync.Outcome.DONE, Sync.runOnce(context))
            val refused = SyncAccount.status.value.refused
            assertTrue("The server refused: $refused", refused.isEmpty())
            if (db.syncDao().dirtyCount() == 0) break
            delay(1_000)
        } while (System.currentTimeMillis() < until)
        assertEquals("Left unsent", 0, db.syncDao().dirtyCount())
        // Once more, to bring down anything the server merged or changed.
        assertEquals(Sync.Outcome.DONE, Sync.runOnce(context))
        report("after", counts() + ("seconds" to ((System.currentTimeMillis() - started) / 1000).toInt()))
    }

    /** Records on this device that aren't deleted, by table. */
    private fun counts(): Map<String, Int> {
        val sql = AppDatabase.get(context).openHelper.readableDatabase
        return TABLES.associateWith { table ->
            val live = if (table in WITH_DELETED) " WHERE deleted = 0" else ""
            sql.query("SELECT COUNT(*) FROM $table$live").use { it.moveToFirst(); it.getInt(0) }
        }
    }

    private fun report(label: String, counts: Map<String, Int>) {
        val line = "$label " + counts.entries.joinToString(" ") { "${it.key}=${it.value}" }
        Log.i(TAG, line)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("stream", "[counts] $line\n") })
    }

    private companion object {
        const val TAG = "ExistingDataSyncTest"
        const val TIMEOUT_MS = 5 * 60_000L
        val TABLES = listOf(
            "jobs", "runs", "run_crew", "visits", "visit_people", "window_types",
            "people", "crews", "crew_members", "places", "job_notes"
        )
        val WITH_DELETED = setOf("jobs", "runs", "visits", "window_types", "people", "crews", "job_notes")
    }
}
