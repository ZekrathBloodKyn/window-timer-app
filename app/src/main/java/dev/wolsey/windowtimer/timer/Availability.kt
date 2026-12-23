package dev.wolsey.windowtimer.timer

import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.normalized
import dev.wolsey.windowtimer.data.workedMs

/** Stands in for "hasn't arrived yet": far enough ahead that the job is done before then. */
const val NOT_HERE_MS = 100L * 3_600_000L

/**
 * When a person is working. [startMs] and [endMs] count from the timer's start. Before a run
 * begins, times are picked as clock times in [startAt] and [endAt] instead, because the start
 * isn't known yet; [resolve] turns them into offsets. [joining] means they'll turn up later at
 * a time nobody knows yet, so they're left out until an arrival is recorded. [away] holds the
 * times they stepped away mid-run and came back; while they're out, [endMs] marks when they
 * left, and coming back turns that into another gap.
 */
data class Availability(
    val startMs: Long = 0L,
    val endMs: Long? = null,        // null = stays to the end
    val startAt: Long? = null,      // picked clock time (epoch millis), before the run starts
    val endAt: Long? = null,
    val joining: Boolean = false,
    val away: List<Gap> = emptyList()
) {
    /** True while they haven't arrived and nobody knows when they will. */
    val notHere: Boolean get() = joining || startMs >= NOT_HERE_MS

    /** True if they're working [t] ms after the timer's start. */
    fun worksAt(t: Long): Boolean =
        t >= startMs && (endMs == null || t < endMs) && away.none { t in it }

    /** How long they've worked by [elapsedMs] into the run. */
    fun presentMs(elapsedMs: Long): Long =
        workedMs(startMs.coerceAtLeast(0L), (endMs ?: elapsedMs).coerceAtMost(elapsedMs), away)

    /** True if they left at or before [elapsedMs] and haven't come back. */
    fun isOut(elapsedMs: Long): Boolean = endMs != null && endMs <= elapsedMs

    /**
     * Back from being out: the time since they left becomes a gap and they work to the end
     * again. A leave tapped by mistake a moment ago is simply undone.
     */
    fun cameBack(elapsedMs: Long): Availability {
        val left = endMs ?: return this
        val gap = Gap(left, elapsedMs)
        return copy(
            endMs = null,
            endAt = null,
            away = if (gap.toMs - gap.fromMs < MIN_GAP_MS) away else (away + gap).normalized()
        )
    }

    /** Offsets from the timer's start, as if the timer started at [now]. */
    fun resolve(now: Long): Availability = Availability(
        startMs = when {
            joining -> NOT_HERE_MS
            startAt != null -> (startAt - now).coerceAtLeast(0L)
            else -> startMs
        },
        endMs = if (endAt != null) (endAt - now).takeIf { it > 0L } else endMs,
        away = away
    )
}

/** Away for less than this and it's treated as a mis-tap rather than a gap. */
const val MIN_GAP_MS = 30_000L

/** Keeps the settings as one string so they survive rotation and leaving the screen. */
object AvailabilityCodec {

    /** Writes everyone's times as one string, leaving out anyone working the whole job. */
    fun encode(map: Map<String, Availability>): String =
        map.filter { (_, a) ->
            a.startMs > 0 || a.endMs != null || a.startAt != null || a.endAt != null ||
                    a.joining || a.away.isNotEmpty()
        }.entries.joinToString(";") { (id, a) ->
            "$id:${a.startMs}:${a.endMs ?: ""}:${a.startAt ?: ""}:${a.endAt ?: ""}:" +
                    "${if (a.joining) 1 else 0}:" +
                    a.away.joinToString(",") { "${it.fromMs}-${it.toMs}" }
        }

    /** Reads times written by [encode]. Parts that can't be read are skipped. */
    fun decode(text: String): Map<String, Availability> =
        text.split(';').mapNotNull { part ->
            val fields = part.split(':')
            if (fields.size < 3) return@mapNotNull null
            val id = fields[0].takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            id to Availability(
                startMs = fields[1].toLongOrNull() ?: 0L,
                endMs = fields[2].toLongOrNull(),
                startAt = fields.getOrNull(3)?.toLongOrNull(),
                endAt = fields.getOrNull(4)?.toLongOrNull(),
                joining = fields.getOrNull(5) == "1",
                away = fields.getOrNull(6).orEmpty().split(',').mapNotNull { g ->
                    val ends = g.split('-')
                    val from = ends.getOrNull(0)?.toLongOrNull()
                    val to = ends.getOrNull(1)?.toLongOrNull()
                    if (from != null && to != null) Gap(from, to) else null
                }
            )
        }.toMap()
}