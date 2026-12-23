package dev.wolsey.windowtimer.data

/**
 * A stretch of a run when someone stepped away and came back, from [fromMs] up to [toMs],
 * both counted from the run's start.
 */
data class Gap(val fromMs: Long, val toMs: Long) {
    /** Whether [t] falls in this gap: from [fromMs], up to but not including [toMs]. */
    operator fun contains(t: Long): Boolean = t in fromMs until toMs

    /** How much of this gap falls between [start] and [end]. */
    fun overlap(start: Long, end: Long): Long =
        (minOf(toMs, end) - maxOf(fromMs, start)).coerceAtLeast(0L)
}

/** Puts gaps in order and joins any that touch or overlap, dropping empty ones. */
fun List<Gap>.normalized(): List<Gap> {
    val out = mutableListOf<Gap>()
    filter { it.toMs > it.fromMs }.sortedBy { it.fromMs }.forEach { g ->
        val last = out.lastOrNull()
        if (last != null && g.fromMs <= last.toMs) out[out.size - 1] = last.copy(toMs = maxOf(last.toMs, g.toMs))
        else out += g
    }
    return out
}

/** Time between [start] and [end] that isn't inside one of the gaps. */
fun workedMs(start: Long, end: Long, gaps: List<Gap>): Long {
    if (end <= start) return 0L
    return (end - start - gaps.normalized().sumOf { it.overlap(start, end) }).coerceAtLeast(0L)
}
