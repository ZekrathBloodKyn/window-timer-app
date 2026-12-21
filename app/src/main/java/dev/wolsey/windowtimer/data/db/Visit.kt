package dev.wolsey.windowtimer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Time spent at a job: when you arrived and, once marked, when you left. [people] holds the
 * ids of who was there, comma-separated; visits saved before people were recorded have none.
 */
@Entity(
    tableName = "visits",
    indices = [Index(value = ["arrivedAt"]), Index(value = ["jobName"])]
)
data class Visit(
    val jobName: String,
    val arrivedAt: Long,           // epoch millis
    val departedAt: Long? = null,  // null until departure is marked
    @ColumnInfo(defaultValue = "") val people: String = "",
    @PrimaryKey(autoGenerate = true) val id: Long = 0
) {
    /** Who was there, as saved. Empty for visits saved before people were recorded. */
    @get:Ignore
    val personIds: List<Long>
        get() = people.split(',').mapNotNull { it.trim().toLongOrNull() }

    /** Who was there; a visit with nobody saved counts as the owner's, like a run without a crew. */
    fun personIdsOr(ownerId: Long): List<Long> = personIds.ifEmpty { listOf(ownerId) }

    companion object {
        fun encodePeople(ids: Collection<Long>): String = ids.distinct().joinToString(",")
    }
}
