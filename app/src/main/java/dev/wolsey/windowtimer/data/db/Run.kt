package dev.wolsey.windowtimer.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember

/**
 * One finished timer run, with who worked it. Stored as a [RunRow] and one [RunCrewRow]
 * per crew member; [RunStore][dev.wolsey.windowtimer.data.store.RunStore] reads and writes it.
 */
data class Run(
    val jobName: String,
    val startedAt: Long,   // epoch millis
    val plannedMs: Long,   // the estimate when the run started
    val actualMs: Long,    // how long it really took
    val interior: Int,     // interior windows actually done
    val exterior: Int,     // exterior windows actually done
    val plannedInterior: Int = interior,
    val plannedExterior: Int = exterior,
    val visitId: String? = null,
    val breakdown: String = "",
    val plannedBreakdown: String = "",
    /** Who worked it, in order. Empty for runs recorded before crews existed. */
    val crew: List<CrewMember> = emptyList(),
    /** "" until it's saved. */
    val id: String = ""
) {
    val windows: Int get() = interior + exterior

    /** True when fewer windows were done than planned. */
    val isPartial: Boolean
        get() = interior < plannedInterior || exterior < plannedExterior

    /** Actual windows per hour for this run, or null if it can't be worked out. */
    val actualPace: Double?
        get() = if (actualMs > 0 && windows > 0) windows * 3_600_000.0 / actualMs else null

    /** The row to store, for the job [jobId] and changed at [editedAt]. */
    fun toRow(jobId: String?, editedAt: Long) = RunRow(
        jobName, jobId, startedAt, plannedMs, actualMs, interior, exterior,
        plannedInterior, plannedExterior, visitId, breakdown, plannedBreakdown, id,
        editedAt = editedAt
    )
}

/**
 * A run as stored, without its crew. [jobName] is the job's name when the run was saved;
 * [jobId] links it to a saved job, if there is one, so a renamed job keeps its runs.
 * The sync columns are as on [Job].
 */
@Entity(
    tableName = "runs",
    indices = [Index(value = ["startedAt"]), Index(value = ["jobId"]), Index(value = ["visitId"])]
)
data class RunRow(
    val jobName: String,
    val jobId: String?,
    val startedAt: Long,
    val plannedMs: Long,
    val actualMs: Long,
    val interior: Int,
    val exterior: Int,
    val plannedInterior: Int,
    val plannedExterior: Int,
    val visitId: String?,
    val breakdown: String,
    val plannedBreakdown: String,
    @PrimaryKey val id: String,
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val dirty: Boolean = true
)

/**
 * One person's part in a run. The name and paces are kept, so the run stays correct if the
 * person is renamed or retimed. Their window counts and time away are stored as text, as in
 * [Crew]. Rows aren't synced on their own: they travel with their run.
 */
@Entity(
    tableName = "run_crew",
    foreignKeys = [
        ForeignKey(entity = RunRow::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE)
    ],
    // No foreign key on personId: a synced record can name someone this phone hasn't
    // received yet. Links between shared records are plain ids, as on the server.

    indices = [Index(value = ["runId"]), Index(value = ["personId"])]
)
data class RunCrewRow(
    val runId: String,
    val position: Int,
    val personId: String?,
    val name: String,
    val interiorPace: Int,
    val exteriorPace: Int,
    val counts: String,
    val startMs: Long,
    val endMs: Long?,
    val away: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
) {
    /**
     * Someone deleted before database version 14 has no person any more, so they get a
     * stand-in id that matches nobody, unique to this row (see [Ids.standIn]). Saving it
     * back keeps them unlinked. (From version 14, deleted people stay linked.)
     */
    fun toMember() = CrewMember(
        personId = personId ?: Ids.standIn(id),
        name = name,
        interiorPace = interiorPace,
        exteriorPace = exteriorPace,
        counts = Breakdown.decode(counts),
        startMs = startMs,
        endMs = endMs,
        away = Crew.decodeAway(away)
    )

    companion object {
        /** [personId] is the member's person, or null if they're no longer in the database. */
        fun of(runId: String, position: Int, member: CrewMember, personId: String?) = RunCrewRow(
            runId = runId,
            position = position,
            personId = personId,
            name = member.name,
            interiorPace = member.interiorPace,
            exteriorPace = member.exteriorPace,
            counts = Breakdown.encode(member.counts),
            startMs = member.startMs,
            endMs = member.endMs,
            away = Crew.encodeAway(member.away)
        )
    }
}

/** A run read back with its crew. */
data class RunWithCrew(
    @Embedded val run: RunRow,
    @Relation(parentColumn = "id", entityColumn = "runId") val crew: List<RunCrewRow>
) {
    /**
     * The run, under [jobName] (by default the name it was saved under; RunStore passes the job's
     * current name).
     */
    fun toRun(jobName: String = run.jobName) = Run(
        jobName, run.startedAt, run.plannedMs, run.actualMs, run.interior, run.exterior,
        run.plannedInterior, run.plannedExterior, run.visitId, run.breakdown, run.plannedBreakdown,
        crew.sortedBy { it.position }.map { it.toMember() }, run.id
    )
}
