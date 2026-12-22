package dev.wolsey.windowtimer.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A note or reminder attached to a saved job, by its id so it follows the job through renames.
 * A note is shown whenever the job is picked. A reminder pops up each time the job is picked
 * until it's marked [done]. The sync columns are as on [Job].
 */
@Entity(
    tableName = "job_notes",
    indices = [Index(value = ["jobId"])]
)
data class JobNote(
    val jobId: String,
    val text: String,
    val createdAt: Long,
    val isReminder: Boolean,
    val done: Boolean = false,
    @PrimaryKey val id: String = "",
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)
