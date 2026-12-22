package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.TypePaces
import dev.wolsey.windowtimer.data.db.IdRewrite
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.ui.timer.CountRow
import dev.wolsey.windowtimer.ui.timer.RunInputs
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.json.JSONObject
import org.junit.Test

/** Swapping old numeric ids for text ones inside saved text, for the upgrade to version 13. */
class IdRewriteTest {

    private val types = mapOf("1" to "standardaaaaaaa", "2" to "frenchaaaaaaaaa")
    private val people = mapOf("1" to "meaaaaaaaaaaaaa", "3" to "samaaaaaaaaaaaa")

    @Test
    fun newIdsLookLikeTheServers() {
        val ids = List(1_000) { Ids.new() }
        assertTrue(ids.all { Regex("[a-z][a-z0-9]{14}").matches(it) })
        assertEquals(ids.size, ids.toSet().size)
        assertFalse(ids.any(Ids::isOld))
        assertTrue(Ids.isOld("12"))
        assertTrue(Ids.isStandIn(Ids.standIn(40)))
    }

    @Test
    fun breakdownsKeepTheirCountsAndGoneTypesKeepTheirNames() {
        val old = """[{"id":1,"name":"Standard","int":12,"ext":10},{"id":9,"name":"Arched","int":3,"ext":0}]"""
        assertEquals(
            listOf(
                TypeCount("standardaaaaaaa", "Standard", 12, 10),
                TypeCount("~9", "Arched", 3, 0)
            ),
            Breakdown.decode(IdRewrite.breakdown(old, types))
        )
        assertEquals("", IdRewrite.breakdown("", types))
        assertEquals("not json", IdRewrite.breakdown("not json", types))
    }

    @Test
    fun pacesForGoneTypesAreDropped() {
        val old = """{"2":{"i":10},"9":{"i":5,"e":4}}"""
        val paces = TypePaces.decode(IdRewrite.typePaces(old, types))
        assertEquals(setOf("frenchaaaaaaaaa"), paces.keys)
        assertEquals(10, paces.getValue("frenchaaaaaaaaa").interior)
        assertEquals("", IdRewrite.typePaces("""{"9":{"i":5}}""", types))
    }

    @Test
    fun crewListsDropAnyoneGone() {
        assertEquals("meaaaaaaaaaaaaa,samaaaaaaaaaaaa", IdRewrite.idList("1,7,3", people))
        assertEquals("", IdRewrite.idList("", people))
        val times = IdRewrite.availability("3:600000:;7:0:", people)
        assertEquals(setOf("samaaaaaaaaaaaa"), AvailabilityCodec.decode(times).keys)
    }

    @Test
    fun aRunInProgressReadsBackWithTheNewIds() {
        val old = """{"jobName":"Smith House","address":"12 Oak St",
            "rows":[{"typeId":1,"name":"Standard","interior":"20","exterior":"18"},
                    {"typeId":9,"name":"Arched","interior":"","exterior":"4"}],
            "crewIds":[1,3,7],"availability":"3:600000::;7:0::","unknownIds":"3,7"}"""
        val inputs = RunInputs.decode(IdRewrite.runInputs(old, people, types))!!
        assertEquals(
            listOf(CountRow("standardaaaaaaa", "Standard", "20", "18"), CountRow("~9", "Arched", "", "4")),
            inputs.rows
        )
        assertEquals(listOf("meaaaaaaaaaaaaa", "samaaaaaaaaaaaa"), inputs.crewIds)
        assertEquals(setOf("samaaaaaaaaaaaa"), AvailabilityCodec.decode(inputs.availability).keys)
        assertEquals("samaaaaaaaaaaaa", inputs.unknownIds)
    }

    @Test
    fun rewritingTwiceChangesNothing() {
        val once = IdRewrite.runInputs(
            """{"jobName":"x","address":"","rows":[{"typeId":9,"name":"Arched","interior":"","exterior":""}],
            "crewIds":[1,3],"availability":"3:0::","unknownIds":"3"}""", people, types
        )
        assertEquals(once, IdRewrite.runInputs(once, people, types))
        val last = IdRewrite.idList("1,3", people)
        assertEquals(last, IdRewrite.idList(last, people))
    }

    @Test
    fun theServicesPlannedCountsGetTheNewIds() {
        val old = JSONObject().put("jobName", "x")
            .put("plannedBreakdown", """[{"id":2,"name":"French","int":4,"ext":0}]""").toString()
        val planned = JSONObject(IdRewrite.serviceSnapshot(old, types)).getString("plannedBreakdown")
        assertEquals(listOf(TypeCount("frenchaaaaaaaaa", "French", 4, 0)), Breakdown.decode(planned))
    }
}
