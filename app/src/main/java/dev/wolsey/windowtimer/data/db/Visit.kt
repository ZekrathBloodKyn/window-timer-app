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
    val id: Long = 0
) {
    /** The people who were there and are still in the app. */
    val personIds: List<Long> get() = people.mapNotNull { it.personId }

    /**
     * Who was there; a visit with nobody saved counts as the owner's, like a run without a
     * crew. One whose people have all since been deleted still isn't the owner's.
     */
    fun personIdsOr(ownerId: Long): List<Long> = if (people.isEmpty()) listOf(ownerId) else personIds

    fun toRow() = VisitRow(jobName, arrivedAt, departedAt, sweeping, id)

    companion object {
        /** The people with these ids, each once; their names are filled in when saved. */
        fun peopleOf(ids: Collection<Long>): List<VisitPerson> = ids.distinct().map { VisitPerson(it) }
    }
}

/** Someone at a visit. [personId] is null once they're deleted; [name] is kept for history. */
data class VisitPerson(val personId: Long?, val name: String = "")

/** A visit as stored, without its people. */
@Entity(
    tableName = "visits",
    indices = [Index(value = ["arrivedAt"]), Index(value = ["jobName"])]
)
data class VisitRow(
    val jobName: String,
    val arrivedAt: Long,
    val departedAt: Long?,
    @ColumnInfo(defaultValue = "0") val sweeping: Boolean = false,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)

/** One person at a visit. Deleting the visit removes it; deleting the person clears [personId]. */
@Entity(
    tableName = "visit_people",
    foreignKeys = [
        ForeignKey(entity = VisitRow::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Person::class, parentColumns = ["id"], childColumns = ["personId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index(value = ["visitId"]), Index(value = ["personId"])]
)
data class VisitPersonRow(
    val visitId: Long,
    val position: Int,
    val personId: Long?,
    val name: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)

/** A visit read back with its people. */
data class VisitWithPeople(
    @Embedded val visit: VisitRow,
    @Relation(parentColumn = "id", entityColumn = "visitId") val people: List<VisitPersonRow>
) {
    fun toVisit() = Visit(
        visit.jobName, visit.arrivedAt, visit.departedAt,
        people.sortedBy { it.position }.map { VisitPerson(it.personId, it.name) },
        visit.sweeping,
        visit.id
    )
}
