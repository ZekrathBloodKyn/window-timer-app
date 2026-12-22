package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.LocalEdit
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.RunCrewRow
import dev.wolsey.windowtimer.data.db.RunRow
import dev.wolsey.windowtimer.data.db.RunWithCrew
import dev.wolsey.windowtimer.data.db.SavedCrewMemberRow
import dev.wolsey.windowtimer.data.db.SavedCrewRow
import dev.wolsey.windowtimer.data.db.SavedCrewWithMembers
import dev.wolsey.windowtimer.data.db.SyncState
import dev.wolsey.windowtimer.data.db.VisitPersonRow
import dev.wolsey.windowtimer.data.db.VisitRow
import dev.wolsey.windowtimer.data.db.VisitWithPeople
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.data.sync.SyncJson
import dev.wolsey.windowtimer.data.sync.SyncRules
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/** Syncing's decisions and the records it sends, without a server. */
class SyncTest {

    /** What the server sends back: the record as sent, plus its own fields. */
    private fun fromServer(sent: JSONObject): JSONObject =
        JSONObject(sent.toString()).put("updated", "2026-12-22 09:07:59.158Z").put("editedBy", "someone")

    // ---------------------------------------------------------------- the latest edit wins

    @Test
    fun aNewerChangeOnThisPhoneIsKeptAndAnOlderOneReplaced() {
        assertTrue(SyncRules.keepLocal(LocalEdit(editedAt = 200, dirty = true), remoteEditedAt = 100))
        assertFalse(SyncRules.keepLocal(LocalEdit(editedAt = 100, dirty = true), remoteEditedAt = 200))
    }

    @Test
    fun onEqualTimesTheServersCopyWins() {
        assertFalse(SyncRules.keepLocal(LocalEdit(editedAt = 100, dirty = true), remoteEditedAt = 100))
    }

    @Test
    fun aRowWithNothingToSendTakesWhateverComes() {
        // Even an older copy: what's on the server is what everyone has.
        assertFalse(SyncRules.keepLocal(LocalEdit(editedAt = 300, dirty = false), remoteEditedAt = 100))
        assertFalse(SyncRules.keepLocal(null, remoteEditedAt = 100))
    }

    @Test
    fun aDeleteAndAnEditAreDecidedByTimeLikeAnyOtherEdits() {
        val job = Job("Smith", 1, 0, 0L, id = "aaaaaaaaaaaaaaa", editedAt = 100)
        // Deleted on the server later than this phone's edit: the delete wins.
        val deletedLater = fromServer(SyncJson.job(job.copy(deleted = true, editedAt = 300)))
        assertFalse(SyncRules.keepLocal(LocalEdit(200, true), deletedLater.getLong("editedAt")))
        assertTrue(SyncJson.jobFrom(deletedLater).deleted)
        // Deleted here after the server's edit: this phone's delete is kept and sent.
        assertTrue(SyncRules.keepLocal(LocalEdit(400, true), 300))
    }

    // ---------------------------------------------------------------- records to JSON and back

    @Test
    fun peopleTypesJobsAndNotesComeBackAsTheyWent() {
        val person = Person(
            "Sam", 18, 16, isOwner = false, id = "samaaaaaaaaaaaa",
            typePaces = """{"frenchaaaaaaaa":{"i":10}}""", userId = "useraaaaaaaaaaa", editedAt = 5, dirty = true
        )
        val back = SyncJson.personFrom(fromServer(SyncJson.person(person)), isOwner = true)
        assertEquals(person.copy(isOwner = true, dirty = false), back.copy(typePaces = person.typePaces))
        assertEquals(JSONObject(person.typePaces).toString(), JSONObject(back.typePaces).toString())

        val type = WindowType("French", 12, 11, isStandard = false, id = "frenchaaaaaaaaa", editedAt = 6)
        assertEquals(type.copy(dirty = false), SyncJson.typeFrom(fromServer(SyncJson.type(type))))

        val job = Job(
            "Smith House", 16, 6, 100L, "12 Oak St",
            """[{"id":"standardaaaaaaa","name":"Standard","int":16,"ext":6}]""",
            "construction", linkedJobId = "otherjobaaaaaaa", id = "jobaaaaaaaaaaaa", editedAt = 7
        )
        // (Counts compare decoded: JSON key order isn't kept by every JSON library.)
        val jobBack = SyncJson.jobFrom(fromServer(SyncJson.job(job)))
        assertEquals(job.copy(dirty = false), jobBack.copy(breakdown = job.breakdown))
        assertEquals(Breakdown.decode(job.breakdown), Breakdown.decode(jobBack.breakdown))

        val note = JobNote("jobaaaaaaaaaaaa", "gate code", 300L, isReminder = true, done = true, id = "noteaaaaaaaaaaa", editedAt = 8)
        assertEquals(note.copy(dirty = false), SyncJson.noteFrom(fromServer(SyncJson.note(note))))
    }

    @Test
    fun emptyLinksAndJsonUseTheServersConventions() {
        val job = Job("Plain", 1, 0, 0L, id = "jobaaaaaaaaaaaa", editedAt = 1)
        val sent = SyncJson.job(job)
        assertEquals("", sent.getString("linkedJobId"))
        // Sent as null, not left out, so clearing a value on this phone clears it on the server.
        assertTrue(sent.has("breakdown") && sent.isNull("breakdown"))
        val back = SyncJson.jobFrom(fromServer(sent))
        assertNull(back.linkedJobId)
        assertEquals("", back.breakdown)

        val person = Person("Me", 24, 22, isOwner = true, id = "meaaaaaaaaaaaaa", editedAt = 1)
        val sentPerson = SyncJson.person(person)
        assertEquals("", sentPerson.getString("user"))
        assertTrue(sentPerson.isNull("typePaces"))
        assertFalse("The server doesn't hold which phone is whose", sentPerson.has("isOwner"))
    }

    @Test
    fun aRunCarriesItsCrewInOrder() {
        val run = RunRow(
            "Smith House", "jobaaaaaaaaaaaa", 2000L, 3_600_000L, 3_500_000L, 19, 6, 16, 6,
            "visitaaaaaaaaaa", """[{"id":"standardaaaaaaa","name":"Standard","int":19,"ext":6}]""", "",
            id = "runaaaaaaaaaaaa", editedAt = 9
        )
        val crew = listOf(
            RunCrewRow("runaaaaaaaaaaaa", 1, null, "Gone", 20, 20, "", 0L, 1_800_000L, "", id = 41),
            RunCrewRow(
                "runaaaaaaaaaaaa", 0, "meaaaaaaaaaaaaa", "Me", 24, 22,
                """[{"id":"standardaaaaaaa","name":"Standard","int":14,"ext":6}]""", 600_000L, null,
                "[[60000,120000]]", id = 40
            )
        )
        val sent = SyncJson.run(RunWithCrew(run, crew))
        val list = sent.getJSONArray("crew")
        assertEquals(listOf("Me", "Gone"), (0 until list.length()).map { list.getJSONObject(it).getString("name") })
        assertEquals("", list.getJSONObject(1).getString("personId"))
        assertTrue(list.getJSONObject(0).isNull("endMs"))

        val (row, rows) = SyncJson.runFrom(fromServer(sent))
        assertEquals(run.copy(dirty = false), row.copy(breakdown = run.breakdown))
        assertEquals(Breakdown.decode(run.breakdown), Breakdown.decode(row.breakdown))
        // Child rows get new local row ids; everything else comes back.
        assertEquals(
            crew.sortedBy { it.position }.mapIndexed { i, c -> c.copy(position = i, id = 0, counts = "") },
            rows.map { it.copy(counts = "") }
        )
        assertEquals(
            crew.sortedBy { it.position }.map { Breakdown.decode(it.counts) },
            rows.map { Breakdown.decode(it.counts) }
        )
    }

    @Test
    fun aVisitCarriesItsPeopleAndAnOpenVisitStaysOpen() {
        val visit = VisitRow("smith house", "jobaaaaaaaaaaaa", 1000L, null, "visitaaaaaaaaaa", editedAt = 3)
        val people = listOf(
            VisitPersonRow("visitaaaaaaaaaa", 0, "meaaaaaaaaaaaaa", "Me", id = 1),
            VisitPersonRow("visitaaaaaaaaaa", 1, null, "Gone", id = 2)
        )
        val sent = SyncJson.visit(VisitWithPeople(visit, people))
        assertEquals(0L, sent.getLong("departedAt"))
        val (row, rows) = SyncJson.visitFrom(fromServer(sent))
        assertEquals(visit.copy(dirty = false), row)
        assertEquals(people.map { it.copy(id = 0) }, rows)
        assertEquals(9000L, SyncJson.visitFrom(fromServer(SyncJson.visit(VisitWithPeople(visit.copy(departedAt = 9000L), people)))).first.departedAt)
    }

    @Test
    fun aSweepingVisitStaysOneAndOldRecordsAreNot() {
        val visit = VisitRow("smith house", null, 1000L, 2000L, "visitaaaaaaaaaa", editedAt = 3, sweeping = true)
        val sent = SyncJson.visit(VisitWithPeople(visit, emptyList()))
        assertEquals(true, SyncJson.visitFrom(fromServer(sent)).first.sweeping)
        // A record from before the field existed has none: an ordinary visit.
        sent.remove("sweeping")
        assertEquals(false, SyncJson.visitFrom(fromServer(sent)).first.sweeping)
    }

    @Test
    fun aCrewCarriesItsMembersInOrder() {
        val crew = SavedCrewRow("Us", "crewaaaaaaaaaaa", editedAt = 4)
        val members = listOf(
            SavedCrewMemberRow("crewaaaaaaaaaaa", "samaaaaaaaaaaaa", 1),
            SavedCrewMemberRow("crewaaaaaaaaaaa", "meaaaaaaaaaaaaa", 0)
        )
        val sent = SyncJson.crew(SavedCrewWithMembers(crew, members))
        assertEquals(JSONArray(listOf("meaaaaaaaaaaaaa", "samaaaaaaaaaaaa")).toString(), sent.getJSONArray("members").toString())
        val (row, rows) = SyncJson.crewFrom(fromServer(sent))
        assertEquals(crew.copy(dirty = false), row)
        assertEquals(members.sortedBy { it.position }, rows)
    }

    // ---------------------------------------------------------------- pulling in pages

    @Test
    fun pullsStartALittleBeforeTheCursorAndPageOnByTimeThenId() {
        assertNull(SyncRules.firstPageFilter(null))
        assertNull(SyncRules.firstPageFilter(SyncState("jobs")))
        val start = SyncRules.firstPageFilter(SyncState("jobs", "2026-12-22 09:08:00.000Z", "x"))
        assertEquals("updated >= \"2026-12-22 09:07:55.000Z\"", start)
        assertEquals(
            "$start && (updated > \"2026-12-22 09:09:00.000Z\" || (updated = \"2026-12-22 09:09:00.000Z\" && id > \"abc\"))",
            SyncRules.nextPageFilter(start, "2026-12-22 09:09:00.000Z", "abc")
        )
        // Across midnight and a year.
        assertEquals("2026-12-31 23:59:57.500Z", SyncRules.shift("2027-01-01 00:00:02.500Z", -5_000))
    }

    @Test
    fun namesAreQuotedSafelyAndMatchedIgnoringCase() {
        assertEquals("name:lower = \"o\\\"brien \\\\ sons\" && deleted = false", SyncRules.sameNameFilter("O\"Brien \\ Sons"))
    }

    @Test
    fun theClockOffsetIsServerTimeMinusTheMiddleOfTheRequest() {
        assertEquals(500L, SyncRules.clockOffset(sentAt = 1_000, receivedAt = 1_200, serverNow = 1_600))
        assertEquals(-100L, SyncRules.clockOffset(sentAt = 1_000, receivedAt = 1_000, serverNow = 900))
    }

    // ---------------------------------------------------------------- merging two window types

    @Test
    fun mergingATypeRenamesItInCountsAndPaces() {
        val counts = """[{"id":"mine","name":"French","int":3,"ext":0},{"id":"std","name":"Standard","int":1,"ext":0}]"""
        val renamed = JSONArray(SyncRules.renameTypeInCounts(counts, "mine", "theirs"))
        assertEquals("theirs", renamed.getJSONObject(0).getString("id"))
        assertEquals("std", renamed.getJSONObject(1).getString("id"))
        assertEquals(counts, SyncRules.renameTypeInCounts(counts, "nothere", "theirs"))
        assertEquals("", SyncRules.renameTypeInCounts("", "mine", "theirs"))

        assertEquals("""{"theirs":{"i":10}}""", SyncRules.renameTypeInPaces("""{"mine":{"i":10}}""", "mine", "theirs"))
        // Paces already set for the type merged into are kept.
        assertEquals("""{"theirs":{"i":7}}""", SyncRules.renameTypeInPaces("""{"mine":{"i":10},"theirs":{"i":7}}""", "mine", "theirs"))
    }

    @Test
    fun aTokensExpiryIsReadFromTheTokenItself() {
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding()
        val payload = b64.encodeToString("""{"id":"abc","exp":1800000000,"type":"auth"}""".toByteArray())
        assertEquals(1_800_000_000_000L, Auth.expiresAt("eyJhbGciOiJIUzI1NiJ9.$payload.sig"))
        assertNull(Auth.expiresAt("not a token"))
        assertNull(Auth.expiresAt("a.b.c"))
    }

    @Test
    fun onlyHttpsAddressesExceptTheTestServerInDebugBuilds() {
        assertNull(SyncAccount.problemWith("https://timer.example.com", debug = false))
        assertTrue(SyncAccount.problemWith("http://timer.example.com", debug = true) != null)
        // The device tests' throwaway server: debug builds only.
        assertNull(SyncAccount.problemWith("http://127.0.0.1:18090", debug = true))
        assertTrue(SyncAccount.problemWith("http://127.0.0.1:18090", debug = false) != null)
        // Not something that only starts like it.
        assertTrue(SyncAccount.problemWith("http://127.0.0.1.example.com", debug = true) != null)
        assertTrue(SyncAccount.problemWith("http://127.0.0.1:18090@example.com", debug = true) != null)
    }
}
