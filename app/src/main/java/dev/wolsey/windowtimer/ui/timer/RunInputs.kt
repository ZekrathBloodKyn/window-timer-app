package dev.wolsey.windowtimer.ui.timer

import android.content.Context
import dev.wolsey.windowtimer.timer.ActiveRun
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What was entered on the timer screen for the run in progress: the job, the counts, the
 * crew and their times. Saved alongside the service's side of the run (see ActiveRun),
 * so a reopened app shows the same run, and Finish records the right people and windows.
 */
data class RunInputs(
    val jobName: String,
    val address: String,
    val rows: List<CountRow>,
    val crewIds: List<String>,
    val availability: String,
    val unknownIds: String
) {
    /** The inputs as JSON, for saving with the run. */
    fun encode(): String = JSONObject()
        .put("jobName", jobName)
        .put("address", address)
        .put("rows", JSONArray().apply {
            rows.forEach {
                put(
                    JSONObject()
                        .put("typeId", it.typeId)
                        .put("name", it.name)
                        .put("interior", it.interior)
                        .put("exterior", it.exterior)
                )
            }
        })
        .put("crewIds", JSONArray(crewIds))
        .put("availability", availability)
        .put("unknownIds", unknownIds)
        .toString()

    companion object {
        /** Reads what [encode] wrote; null if it's missing or can't be read. */
        fun decode(text: String?): RunInputs? {
            if (text.isNullOrBlank()) return null
            return try {
                val o = JSONObject(text)
                val rows = o.getJSONArray("rows")
                val crew = o.getJSONArray("crewIds")
                RunInputs(
                    jobName = o.getString("jobName"),
                    address = o.getString("address"),
                    rows = (0 until rows.length()).map { i ->
                        val r = rows.getJSONObject(i)
                        CountRow(
                            typeId = r.get("typeId").toString(),
                            name = r.getString("name"),
                            interior = r.getString("interior"),
                            exterior = r.getString("exterior")
                        )
                    },
                    crewIds = (0 until crew.length()).map { crew.get(it).toString() },
                    availability = o.getString("availability"),
                    unknownIds = o.getString("unknownIds")
                )
            } catch (_: JSONException) {
                null
            }
        }

        fun save(context: Context, inputs: RunInputs) = ActiveRun.saveInputs(context, inputs.encode())

        /** What was entered for the run in progress, or null when no run is saved. */
        fun load(context: Context): RunInputs? = decode(ActiveRun.loadInputs(context))
    }
}
