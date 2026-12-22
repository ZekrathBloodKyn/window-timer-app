package dev.wolsey.windowtimer

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.TypePaces
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.RunCrewRow
import dev.wolsey.windowtimer.data.db.RunRow
import dev.wolsey.windowtimer.data.db.SavedCrewMemberRow
import dev.wolsey.windowtimer.data.db.SavedCrewRow
import dev.wolsey.windowtimer.data.db.VisitPersonRow
import dev.wolsey.windowtimer.data.db.VisitRow
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.sync.PocketBase
import dev.wolsey.windowtimer.data.sync.SyncEngine
import dev.wolsey.windowtimer.data.sync.SyncRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two phones syncing through a real PocketBase. Each "phone" is its own in-memory database
 * with its own account: an admin and a member. Nothing touches the app's own data.
 *
 * Needs a throwaway server with the app's migrations and hooks and those two accounts:
 * server/tests/app-sync.sh starts one and runs this test with its address. Run any other
 * way, the test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class SyncServerTest {

    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server: String? = args.getString("server")

    /** One phone: its database, its account, and its sync. */
    private inner class Phone(email: String) {
        val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        /** Signed in once per account for the whole class: the server allows ten sign-ins a minute. */
        val auth: Auth = signedIn.getOrPut(email) { PocketBase(server!!).signIn(email, args.getString("password")!!) }
        val api = PocketBase(server!!, auth.token)
        val engine = SyncEngine(db, api, auth.userId)
        suspend fun sync() = withContext(Dispatchers.IO) { engine.run() }
    }

    companion object {
        private val signedIn = mutableMapOf<String, Auth>()
    }

    private lateinit var admin: Phone
    private lateinit var member: Phone

    /** Names differ in each test, as they share one server. */
    private val tag = Ids.new().take(5)

    @Before
    fun setUp() {
        assumeTrue("No test server given; see server/tests/app-sync.sh", server != null)
        runBlocking(Dispatchers.IO) {
            admin = Phone(args.getString("adminEmail")!!)
            member = Phone(args.getString("memberEmail")!!)
            val sentAt = System.currentTimeMillis()
            val now = admin.api.serverTime()
            EditClock.offsetMs = SyncRules.clockOffset(sentAt, System.currentTimeMillis(), now)
        }
    }

    @After
    fun tearDown() {
        if (::admin.isInitialized) admin.db.close()
        if (::member.isInitialized) member.db.close()
    }

    private fun now() = EditClock.now()

    @Test
    fun everythingOnePhoneRecordsReachesTheOther() = runBlocking {
        val type = WindowType("Arched $tag", 10, 9, id = Ids.new(), editedAt = now())
        val sam = Person(
            "Sam $tag", 18, 16, id = Ids.new(), editedAt = now(),
            typePaces = TypePaces.encode(mapOf(type.id to dev.wolsey.windowtimer.data.TypePace(8, null)))
        )
        val counts = Breakdown.encode(listOf(TypeCount(type.id, type.name, 4, 2)))
        val job = Job("Smith $tag", 4, 2, 100L, "12 Oak St", counts, id = Ids.new(), editedAt = now())
        val note = JobNote(job.id, "gate code", 5L, isReminder = true, id = Ids.new(), editedAt = now())
        val visit = VisitRow(job.name, job.id, 1_000L, 9_000L, Ids.new(), now())
        val run = RunRow(job.name, job.id, 2_000L, 3_600_000L, 3_500_000L, 4, 2, 4, 2, visit.id, counts, counts, Ids.new(), now())
        val crew = SavedCrewRow("Us $tag", Ids.new(), now())
        admin.db.withTransaction {
            val d = admin.db.syncDao()
            d.putType(type); d.putPerson(sam); d.putJob(job); d.putNote(note)
            d.putVisit(visit)
            d.putVisitPeople(listOf(VisitPersonRow(visit.id, 0, sam.id, sam.name), VisitPersonRow(visit.id, 1, null, "Gone")))
            d.putRun(run)
            d.putRunCrew(
                listOf(
                    RunCrewRow(run.id, 0, sam.id, sam.name, 18, 16, counts, 60_000L, null, "[[600000,900000]]"),
                    RunCrewRow(run.id, 1, null, "Gone", 20, 20, "", 0L, 1_800_000L, "")
                )
            )
            d.putCrew(crew); d.putCrewMembers(listOf(SavedCrewMemberRow(crew.id, sam.id, 0)))
        }

        admin.sync()
        assertEquals("Nothing left to send", 0, admin.db.syncDao().dirtyCount())
        member.sync()

        val m = member.db
        assertEquals(type.copy(dirty = false), m.windowTypeDao().getAll().single { it.id == type.id })
        val samThere = m.personDao().getAll().single { it.id == sam.id }
        assertEquals(TypePaces.decode(sam.typePaces), TypePaces.decode(samThere.typePaces))
        val jobThere = m.jobDao().findById(job.id)!!
        assertEquals(Breakdown.decode(counts), Breakdown.decode(jobThere.breakdown))
        assertEquals("12 Oak St", jobThere.address)
        assertEquals(listOf("gate code"), m.jobNoteDao().observeForJob(job.id).first().map { it.text })

        val visitThere = m.visitDao().getById(visit.id)!!.toVisit()
        assertEquals(listOf(sam.id, null), visitThere.people.map { it.personId })
        assertEquals(9_000L, visitThere.departedAt)

        val runThere = m.runDao().getById(run.id)!!
        assertEquals(job.id, runThere.run.jobId)
        assertEquals(visit.id, runThere.run.visitId)
        val members = runThere.toRun().crew
        assertEquals(listOf(sam.id), members.take(1).map { it.personId })
        assertTrue("Someone not in the app keeps a stand-in", Ids.isStandIn(members[1].personId))
        assertEquals(listOf(TypeCount(type.id, type.name, 4, 2)), members[0].counts)
        assertEquals(60_000L, members[0].startMs)
        assertEquals(1_800_000L, members[1].endMs)

        assertEquals(listOf(sam.id), m.savedCrewDao().observeAll().first().single { it.crew.id == crew.id }.toSavedCrew().ids)
        assertEquals("Pulled rows aren't sent back", 0, m.syncDao().dirtyCount())
    }

    @Test
    fun manyRecordsGoInBatchesAndComeBackInPages() = runBlocking {
        val job = Job("Busy $tag", 1, 0, 0L, id = Ids.new(), editedAt = now())
        admin.db.syncDao().putJob(job)
        val count = SyncRules.PAGE_SIZE + 37
        admin.db.withTransaction {
            repeat(count) { admin.db.syncDao().putNote(JobNote(job.id, "note $it", it.toLong(), false, id = Ids.new(), editedAt = now())) }
        }
        admin.sync()
        member.sync()
        assertEquals(count, member.db.jobNoteDao().observeForJob(job.id).first().size)
        // A second pull starts near the cursor and brings nothing new.
        member.sync()
        assertEquals(count, member.db.jobNoteDao().observeForJob(job.id).first().size)
    }

    @Test
    fun theNewerEditWinsWhicheverPhoneSyncsFirst() = runBlocking {
        val job = Job("Edits $tag", 1, 0, 0L, address = "start", id = Ids.new(), editedAt = now())
        admin.db.syncDao().putJob(job)
        admin.sync(); member.sync()

        // The member's edit is newer, but the admin syncs first: the member's still wins.
        val t = now()
        admin.db.jobDao().update(job.copy(address = "admin's", editedAt = t + 1, dirty = true))
        member.db.jobDao().update(job.copy(address = "member's", editedAt = t + 2, dirty = true))
        admin.sync(); member.sync(); admin.sync()
        assertEquals("member's", admin.db.jobDao().findById(job.id)!!.address)
        assertEquals("member's", member.db.jobDao().findById(job.id)!!.address)

        // The other way round: the older edit reaches the server second and is turned away.
        admin.db.jobDao().update(job.copy(address = "newer", editedAt = t + 20, dirty = true))
        member.db.jobDao().update(job.copy(address = "older", editedAt = t + 10, dirty = true))
        admin.sync(); member.sync()
        assertEquals("newer", member.db.jobDao().findById(job.id)!!.address)
        assertFalse(member.db.jobDao().findById(job.id)!!.dirty)
        assertTrue("A newer edit elsewhere isn't a problem to report", member.engine.refused.isEmpty())
    }

    @Test
    fun aDeleteReachesTheOtherPhone() = runBlocking {
        val job = Job("Gone $tag", 1, 0, 0L, id = Ids.new(), editedAt = now())
        admin.db.syncDao().putJob(job)
        admin.sync(); member.sync()
        assertNotNull(member.db.jobDao().findByName(job.name))

        admin.db.jobDao().markDeleted(job.id, now())
        admin.sync(); member.sync()
        assertNull(member.db.jobDao().findByName(job.name))
        assertTrue(member.db.jobDao().findById(job.id)!!.deleted)
    }

    @Test
    fun sameNamedRecordsMadeOfflineBecomeOne() = runBlocking {
        // Both phones add the same job and window type while offline, and use them.
        val adminType = WindowType("Bay $tag", 6, 6, id = Ids.new(), editedAt = now())
        val adminJob = Job("Jones $tag", 1, 0, 0L, id = Ids.new(), editedAt = now())
        admin.db.syncDao().putType(adminType)
        admin.db.syncDao().putJob(adminJob)

        val memberType = WindowType("bay $tag", 7, 7, id = Ids.new(), editedAt = now())
        val counts = Breakdown.encode(listOf(TypeCount(memberType.id, memberType.name, 3, 0)))
        val memberJob = Job("JONES $tag", 3, 0, 0L, breakdown = counts, id = Ids.new(), editedAt = now())
        val memberRun = RunRow(memberJob.name, memberJob.id, 5L, 1L, 1L, 3, 0, 3, 0, null, counts, "", Ids.new(), now())
        val memberNote = JobNote(memberJob.id, "dog", 1L, false, id = Ids.new(), editedAt = now())
        val memberPerson = Person(
            "Kim $tag", 20, 20, id = Ids.new(), editedAt = now(),
            typePaces = TypePaces.encode(mapOf(memberType.id to dev.wolsey.windowtimer.data.TypePace(5, 5)))
        )
        member.db.withTransaction {
            val d = member.db.syncDao()
            d.putType(memberType); d.putJob(memberJob); d.putRun(memberRun); d.putNote(memberNote); d.putPerson(memberPerson)
        }

        admin.sync()
        member.sync()

        val m = member.db
        // The member now uses the admin's records, with the admin's paces.
        assertEquals(adminJob.id, m.jobDao().findByName(adminJob.name)!!.id)
        assertTrue(m.jobDao().findById(memberJob.id)!!.deleted)
        assertEquals(adminType.id, m.windowTypeDao().findByName(adminType.name)!!.id)
        assertEquals(6, m.windowTypeDao().findByName(adminType.name)!!.interiorPace)
        assertTrue(m.windowTypeDao().getAll().none { it.id == memberType.id })
        // Everything that pointed at the member's copies follows.
        val run = m.runDao().getById(memberRun.id)!!.run
        assertEquals(adminJob.id, run.jobId)
        assertEquals(listOf(adminType.id), Breakdown.decode(run.breakdown).map { it.typeId })
        assertEquals(adminJob.id, m.jobNoteDao().observeForJob(adminJob.id).first().single().jobId)
        assertEquals(setOf(adminType.id), TypePaces.decode(m.personDao().getAll().single { it.id == memberPerson.id }.typePaces).keys)

        // Once sent, the admin's phone sees the member's run on the one job.
        member.sync(); admin.sync()
        assertEquals(adminJob.id, admin.db.runDao().getById(memberRun.id)!!.run.jobId)
        assertNull("The merged-away job is deleted everywhere", admin.db.jobDao().findById(memberJob.id)?.takeIf { !it.deleted })
    }

    @Test
    fun aMemberCantChangeSomeoneElsesPaces() = runBlocking {
        val lee = Person("Lee $tag", 20, 18, id = Ids.new(), editedAt = now())
        admin.db.syncDao().putPerson(lee)
        admin.sync(); member.sync()

        member.db.personDao().update(lee.copy(interiorPace = 30, editedAt = now(), dirty = true))
        member.sync()
        val back = member.db.personDao().getAll().single { it.id == lee.id }
        assertEquals("The server's paces come back", 20, back.interiorPace)
        assertFalse(back.dirty)
        assertTrue(member.engine.refused.single().contains("Lee $tag"))

        // Changing only the name is fine.
        member.db.personDao().update(back.copy(name = "Lee B $tag", editedAt = now(), dirty = true))
        member.sync(); admin.sync()
        assertEquals("Lee B $tag", admin.db.personDao().getAll().single { it.id == lee.id }.name)
    }

    @Test
    fun theMembersOwnPersonBecomesTheOneLinkedToTheirAccount() = runBlocking {
        // The member's phone has its "Me", used on a run; it stays on the phone.
        val me = Person("Me", 24, 22, isOwner = true, id = Ids.new(), editedAt = now())
        val run = RunRow("Solo $tag", null, 9L, 1L, 1L, 1, 0, 1, 0, null, "", "", Ids.new(), now())
        member.db.withTransaction {
            member.db.syncDao().putPerson(me)
            member.db.syncDao().putRun(run)
            member.db.syncDao().putRunCrew(listOf(RunCrewRow(run.id, 0, me.id, "Me", 24, 22, "", 0L, null, "")))
        }
        member.sync()
        assertNull("\"Me\" isn't shared", admin.api.get("people", me.id))

        // An admin links a person to the member's account.
        val linked = Person("Pat $tag", 19, 17, id = Ids.new(), userId = member.auth.userId, editedAt = now())
        admin.db.syncDao().putPerson(linked)
        admin.sync()
        member.sync()

        val people = member.db.personDao().everyone()
        assertEquals(linked.id, people.single { it.isOwner }.id)
        assertTrue(people.single { it.id == me.id }.deleted)
        assertEquals(linked.id, member.db.runDao().getById(run.id)!!.crew.single().personId)
    }
}
