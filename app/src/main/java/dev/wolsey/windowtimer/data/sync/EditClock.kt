package dev.wolsey.windowtimer.data.sync

/**
 * When an edit is made, in the sync server's time: this phone's clock plus its measured
 * offset from the server. Each saved change records it, and the latest edit wins.
 * The offset stays 0 until the phone measures it (SYNC_PLAN.md, step 3).
 */
object EditClock {
    @Volatile
    var offsetMs: Long = 0L

    fun now(): Long = System.currentTimeMillis() + offsetMs
}
