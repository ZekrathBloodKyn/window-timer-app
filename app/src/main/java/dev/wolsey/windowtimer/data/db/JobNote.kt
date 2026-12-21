package dev.wolsey.windowtimer.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A note or reminder attached to a saved job, by its id so it follows the job through renames.
 * A note is shown whenever the job is picked. A reminder pops up each time the job is picked
 * until it's marked [done].
 */
@Entity(
    tableName = "job_notes",
    indices = [Index(value = ["jobId"])]
)
data class JobNote(
    val jobId: Long,
    val text: String,
    val createdAt: Long,
    val isReminder: Boolean,
    val done: Boolean = false,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)
