package dev.wolsey.windowtimer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** What kind of job it is. A construction job can be converted to a standard one. */
object JobKind {
    const val STANDARD = "standard"
    const val CONSTRUCTION = "construction"
}

/**
 * A saved job: a name, its window counts, and an optional address. [linkedJobId] points at
 * the job it's tied to, for example the residential job at a site that was once construction.
 * The link is kept two-way by JobStore.
 *
 * Like every shared record, it has a text [id] (see [Ids]), [editedAt] (when it last changed,
 * in server time), [deleted] (deletes are kept, so they reach other phones) and [dirty]
 * (changed since the last sync). Names are unique among jobs that aren't deleted; JobStore
 * checks that, since a deleted job keeps its name.
 */
@Entity(
    tableName = "jobs",
    indices = [Index(value = ["name"])]
)
data class Job(
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val interior: Int,
    val exterior: Int,
    val savedAt: Long,
    val address: String = "",
    val breakdown: String = "",
    val kind: String = JobKind.STANDARD,
    val linkedJobId: String? = null,
    @PrimaryKey val id: String = "",
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true
) {
    val isConstruction: Boolean get() = kind == JobKind.CONSTRUCTION
}
