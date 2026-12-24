package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.sync.Invite
import dev.wolsey.windowtimer.data.sync.InviteStatus
import dev.wolsey.windowtimer.timer.Arrival
import dev.wolsey.windowtimer.timer.InvitePlan
import dev.wolsey.windowtimer.timer.InviteRules
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.SessionInputs
import dev.wolsey.windowtimer.timer.SessionStatus
import dev.wolsey.windowtimer.timer.SharedSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invites to the crew's timer: what gets sent, and what the invited phone does at the start. */
class InviteTest {

    private val now = 100_000_000L
    private val me = "user-me"
    // Kim and Pat have accounts; Ammon doesn't; Ali is this account's own person.
    private val linked = mapOf("kim" to "user-kim", "pat" to "user-pat", "ammon" to "", "ali" to me)

    private fun invite(
        person: String,
        status: InviteStatus = InviteStatus.WAITING,
        job: String = "Smith",
        session: String = "",
        age: Long = 60_000L,
        id: String = "i-$person"
    ) = Invite(id, me, linked.getValue(person), person, job, session, status, now - age)

    private fun changes(plan: InvitePlan, vararg sent: Invite) =
        InviteRules.changes(plan, sent.toList(), linked, me, now)

    @Test
    fun onlyPeopleWithAnotherAccountAreInvited() {
        val c = changes(InvitePlan("Smith", listOf("kim", "ammon", "ali", "nobody")))
        assertEquals(listOf("kim"), c.create)
        assertTrue(c.update.isEmpty() && c.close.isEmpty())
    }

    @Test
    fun anInviteAlreadySentIsntSentAgain() {
        val c = changes(InvitePlan("Smith", listOf("kim")), invite("kim"))
        assertTrue(c.create.isEmpty() && c.update.isEmpty() && c.close.isEmpty())
    }

    @Test
    fun unpickingSomeoneWithdrawsTheirInvite() {
        val c = changes(InvitePlan("Smith", listOf("kim")), invite("kim"), invite("pat"))
        assertEquals(listOf("i-pat"), c.close.map { it.id })
    }

    @Test
    fun renamingTheJobUpdatesTheInvites() {
        val c = changes(InvitePlan("Smith House", listOf("kim")), invite("kim"))
        assertEquals(listOf("i-kim"), c.update.map { it.id })
    }

    @Test
    fun startingTheRunTellsEveryoneWhichTimer() {
        val c = changes(InvitePlan("Smith", listOf("kim", "pat"), "s1"), invite("kim"))
        assertEquals("Kim's invite is started", listOf("i-kim"), c.update.map { it.id })
        assertEquals("Pat, on the crew without an invite, gets a started one", listOf("pat"), c.create)
        val done = changes(InvitePlan("Smith", listOf("kim"), "s1"), invite("kim", InviteStatus.STARTED, session = "s1"))
        assertTrue("Once started, nothing more to send", done.update.isEmpty() && done.create.isEmpty())
    }

    @Test
    fun theRunEndingClosesItsInvites() {
        val c = changes(InvitePlan(), invite("kim", InviteStatus.STARTED, session = "s1"), invite("pat"))
        assertEquals(setOf("i-kim", "i-pat"), c.close.map { it.id }.toSet())
    }

    @Test
    fun anInviteFromAnEarlierRunIsReplaced() {
        // Started for a run that's over, then the crew is picked again for the next one.
        val c = changes(InvitePlan("Jones", listOf("kim")), invite("kim", InviteStatus.STARTED, session = "s0"))
        assertEquals(listOf("i-kim"), c.close.map { it.id })
        assertEquals(listOf("kim"), c.create)
    }

    @Test
    fun aDeclineIsReportedAndNotSentAgain() {
        val c = changes(InvitePlan("Smith", listOf("kim")), invite("kim", InviteStatus.DECLINED))
        assertEquals(listOf("i-kim"), c.declined.map { it.id })
        assertTrue("Kim isn't invited again", c.create.isEmpty())
    }

    @Test
    fun oldInvitesAreClosed() {
        val c = changes(InvitePlan("Smith", listOf("kim")), invite("kim", age = InviteRules.LIFETIME_MS + 1))
        assertEquals(listOf("i-kim"), c.close.map { it.id })
        assertEquals("…and a fresh one sent", listOf("kim"), c.create)
    }

    @Test
    fun aDuplicateIsClosed() {
        val c = changes(InvitePlan("Smith", listOf("kim")), invite("kim", id = "a"), invite("kim", id = "b"))
        assertEquals(listOf("b"), c.close.map { it.id })
    }

    private fun session(id: String, job: String) = SharedSession(
        id = id, jobId = "", jobName = job, status = SessionStatus.RUNNING, startedAtServer = now,
        totalMs = 3_600_000L, interiorMs = 0L, stopwatch = false, plan = IntervalPlan(),
        inputs = SessionInputs(), version = 1
    )

    @Test
    fun theInvitedPhoneJoinsOnlyIfOnsite() {
        val target = session("s1", "Smith")
        assertEquals(Arrival.JOIN, InviteRules.arrival(false, true, null, "", target))
        assertEquals("Not arrived: asked instead", Arrival.NOT_ONSITE, InviteRules.arrival(false, false, null, "", target))
        assertEquals(Arrival.ALREADY, InviteRules.arrival(true, false, target, "Smith", target))
        assertEquals("The same job: the server makes it one timer", Arrival.ALREADY,
            InviteRules.arrival(true, false, null, " smith ", target))
        assertEquals("Timing another job: asked, even onsite", Arrival.BUSY,
            InviteRules.arrival(true, true, session("s2", "Jones"), "Jones", target))
        assertEquals("No job name is never the same job", Arrival.BUSY,
            InviteRules.arrival(true, false, null, "", session("s3", "")))
    }

    @Test
    fun aPlanAndDatesSurviveBeingKept() {
        val plan = InvitePlan("Smith", listOf("kim", "pat"), "s1")
        assertEquals(plan, InvitePlan.decode(plan.encode()))
        assertEquals(InvitePlan(), InvitePlan.decode(null))
        val ms = 1_798_000_000_123L
        assertEquals(ms, Invite.parseDate(Invite.formatDate(ms)))
        assertEquals(ms, Invite.parseDate(Invite.formatDate(ms).replace(' ', 'T')))
    }
}
