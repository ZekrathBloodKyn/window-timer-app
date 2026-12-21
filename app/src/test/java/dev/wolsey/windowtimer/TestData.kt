package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.WindowType
import java.time.LocalDate
import java.time.ZoneOffset

/** Window types, people and runs that several test files share. */
object TestData {
    val standard = WindowType(
        name = "Standard", interiorPace = 24, exteriorPace = 22, isStandard = true, id = 1
    )

    val french = WindowType(
        name = "French", interiorPace = 12, exteriorPace = 11, id = 2
    )

    val types = listOf(standard, french)

    val me = Person(name = "Me", interiorPace = 24, exteriorPace = 22, isOwner = true, id = 1)

    val sam = Person(name = "Sam", interiorPace = 18, exteriorPace = 16, id = 2)

    fun crewRun(): Run {
        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 14, 0))),
            CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 10, 0)))
        )
        return Run(
            jobName = "A", startedAt = 0L, plannedMs = 3_600_000L, actualMs = 3_600_000L,
            interior = 24, exterior = 0, crew = Crew.encode(members)
        )
    }

    fun soloRun() = Run(
        jobName = "B", startedAt = 0L, plannedMs = 3_600_000L, actualMs = 3_600_000L,
        interior = 12, exterior = 0
    )

    fun day(y: Int, m: Int, d: Int) =
        LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    val hour = 3_600_000L
}
