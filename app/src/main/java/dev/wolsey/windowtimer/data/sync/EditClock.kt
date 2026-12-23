package dev.wolsey.windowtimer.data.sync

/**
 * When an edit is made, in the sync server's time: this phone's clock plus its measured
 * offset from the server. Each saved change records it, and the latest edit wins.
 * The offset is 0 until the phone first syncs. Each sync, and the shared timer, measures it
 * again, and [SyncAccount.setClockOffset] keeps it for the next start.
 */
object EditClock {
    @Volatile
    var offsetMs: Long = 0L

    /** The time now, in server time. */
    fun now(): Long = System.currentTimeMillis() + offsetMs
}
