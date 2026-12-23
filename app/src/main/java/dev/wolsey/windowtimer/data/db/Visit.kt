package dev.wolsey.windowtimer.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * Time spent at a job: when you arrived and, once marked, when you left, and who was there.
 * A sweeping visit is time spent sweeping rather than on windows, so it's left out of the
 * on-site pace. Stored as a [VisitRow] and one [VisitPersonRow] per person; visits saved before people
 * were recorded have none.
 */
data class Visit(
    val jobName: String,
    val arrivedAt: Long,           // epoch millis
    val departedAt: Long? = null,  // null until departure is marked
    val people: List<VisitPerson> = emptyList(),
    val sweeping: Boolean = false,
    /** "" until it's saved. */
    val id: String = ""
) {
    /** The people who were there, linked to a person in the app. */
    val personIds: List<String> get() = people.mapNotNull { it.personId }

    /**
     * Who was there; a visit with nobody saved counts as the owner's, like a run without a
     * crew. One whose people have all since been deleted still isn't the owner's.
     */
    fun personIdsOr(ownerId: String): List<String> = if (people.isEmpty()) listOf(ownerId) else personIds

    /** The row to store, for the job [jobId] and changed at [editedAt]. */
    fun toRow(jobId: String?, editedAt: Long) =
        VisitRow(jobName, jobId, arrivedAt, departedAt, id, editedAt, sweeping = sweeping)

    companion object {
        /** The people with these ids, each once; their names are filled in when saved. */
        fun peopleOf(ids: Collection<String>): List<VisitPerson> = ids.distinct().map { VisitPerson(it) }
    }
}

/**
 * Someone at a visit. [personId] is null for someone deleted before database version 14;
 * [name] is kept for history.
 */
data class VisitPerson(val personId: String?, val name: String = "")

/**
 * A visit as stored, without its people. [jobName] and [jobId] are as on [RunRow]; the sync
 * columns are as on [Job].
 */
@Entity(
    tableName = "visits",
    indices = [Index(value = ["arrivedAt"]), Index(value = ["jobName"]), Index(value = ["jobId"])]
)
data class VisitRow(
    val jobName: String,
    val jobId: String?,
    val arrivedAt: Long,
    val departedAt: Long?,
    @PrimaryKey val id: String,
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    @ColumnInfo(defaultValue = "0") val sweeping: Boolean = false
)

/** One person at a visit. Deleting the visit's row removes it. */
@Entity(
    tableName = "visit_people",
    foreignKeys = [
        ForeignKey(entity = VisitRow::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE)
    ],
    // No foreign key on personId: a synced record can name someone this phone hasn't
    // received yet. Links between shared records are plain ids, as on the server.

    indices = [Index(value = ["visitId"]), Index(value = ["personId"])]
)
data class VisitPersonRow(
    val visitId: String,
    val position: Int,
    val personId: String?,
    val name: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)

/** A visit read back with its people. */
data class VisitWithPeople(
    @Embedded val visit: VisitRow,
    @Relation(parentColumn = "id", entityColumn = "visitId") val people: List<VisitPersonRow>
) {
    /**
     * The visit, under [jobName] (by default the name it was saved under; VisitStore passes the
     * job's current name).
     */
    fun toVisit(jobName: String = visit.jobName) = Visit(
        jobName, visit.arrivedAt, visit.departedAt,
        people.sortedBy { it.position }.map { VisitPerson(it.personId, it.name) },
        visit.sweeping,
        visit.id
    )
}
