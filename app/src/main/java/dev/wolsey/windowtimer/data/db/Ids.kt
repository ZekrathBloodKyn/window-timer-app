package dev.wolsey.windowtimer.data.db

import java.security.SecureRandom

/**
 * Record ids: 15 characters of lowercase letters and digits, the format the sync server uses,
 * so the same id works on every phone and on the server. Each starts with a letter, which
 * tells it apart from the numbers used as ids before database version 14.
 */
object Ids {
    const val LENGTH = 15
    private const val LETTERS = "abcdefghijklmnopqrstuvwxyz"
    private const val CHARS = LETTERS + "0123456789"
    private val random = SecureRandom()

    /**
     * A new random id. Made on the phone, so a record can be created offline and keeps its id on
     * the server.
     */
    fun new(): String = buildString(LENGTH) {
        append(LETTERS[random.nextInt(LETTERS.length)])
        repeat(LENGTH - 1) { append(CHARS[random.nextInt(CHARS.length)]) }
    }

    /** A pre-version-13 id (a number), as found in settings saved before the upgrade. */
    fun isOld(id: String): Boolean = id.isNotEmpty() && id.all { it.isDigit() }

    /**
     * A stand-in for someone on a run who was deleted before version 14 and so has no person
     * any more: unique to their crew row, and never a real id.
     */
    fun standIn(rowId: Long): String = "~$rowId"

    /** Whether [id] is a stand-in made by [standIn], which matches no person. */
    fun isStandIn(id: String): Boolean = id.startsWith("~")
}
