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
 */
@Entity(
    tableName = "jobs",
    indices = [Index(value = ["name"], unique = true)]
)
data class Job(
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val interior: Int,
    val exterior: Int,
    val savedAt: Long,
    val address: String = "",
    @ColumnInfo(defaultValue = "") val breakdown: String = "",
    @ColumnInfo(defaultValue = "standard") val kind: String = JobKind.STANDARD,
    val linkedJobId: Long? = null,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
) {
    val isConstruction: Boolean get() = kind == JobKind.CONSTRUCTION
}