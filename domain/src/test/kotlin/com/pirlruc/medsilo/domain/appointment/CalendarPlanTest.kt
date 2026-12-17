package com.pirlruc.medsilo.domain.appointment

import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.CALENDAR
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.OLD_UID
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.OTHER_CALENDAR
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.TEXT
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.UID
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.link
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.meta
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.row
import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.written
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CalendarPlanTest {
    private fun ids(plan: RemovalPlan) = plan.delete.map { it.eventId }

    @Test
    fun anExactCopyEqualsEveryWrittenValueAndTheTextWasRead() {
        assertTrue(CalendarPlan.isExactCopy(written, row(1)))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, text = "edited")))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, text = null)))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, calendar = OTHER_CALENDAR)))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, start = CalendarFixtures.START + 1)))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, end = CalendarFixtures.END + 1)))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, zone = "UTC")))
        assertFalse(CalendarPlan.isExactCopy(written, row(1, zone = null)))
        assertFalse(CalendarPlan.isExactCopy(written, EventRow(meta(1).copy(allDay = true), TEXT)))
    }

    @Test
    fun textIsWantedOnlyWhenTheMetadataAlreadyMatches() {
        val wants = CalendarPlan.wantsText(link())
        assertTrue(wants(meta(1)))
        assertFalse(wants(meta(1, start = CalendarFixtures.START + 1)))
        assertFalse(wants(meta(1, calendar = OTHER_CALENDAR)))
        assertFalse(CalendarPlan.wantsText(link(written = null))(meta(1)))
    }

    @Test
    fun copiesAreDeletedOnlyWhenTheyCarryOurIdAndEqualWhatWasWritten() {
        val plan = CalendarPlan.planCopies(
            link(),
            keepId = 1,
            found = listOf(
                row(1),
                row(2),
                row(3, uid = OLD_UID),
                row(4, text = "edited"),
                row(5, start = CalendarFixtures.START + 60_000),
                row(6, uid = "someone-else"),
                row(7, uid = null),
                row(2),
            ),
        )
        assertEquals(listOf(2L, 3L), ids(plan))
        assertEquals(2, plan.extraCopies)
    }

    @Test
    fun withoutWrittenValuesNothingIsEverAnExactCopy() {
        val plan = CalendarPlan.planCopies(link(written = null), keepId = null, found = listOf(row(1), row(2)))
        assertEquals(emptyList<Long>(), ids(plan))
        assertEquals(2, plan.extraCopies)
    }

    /** TLC MergeTimes: an edited copy made by another app after a crash must survive recovery, whatever the times say. */
    @Test
    fun theMergeTimesTraceNeverDeletesTheEditedCopy() {
        val pending = link(state = LinkState.PENDING_INSERT, eventId = null)
        val ours = row(10)
        val edited = row(11, text = "edited by the other app")
        val plan = CalendarPlan.planAdoption(pending, listOf(edited, ours), emptySet())
        assertEquals(10L, plan.adopt?.meta?.eventId)
        assertEquals(emptyList<EventMeta>(), plan.delete)
        assertEquals(1, plan.extraCopies)
        val onlyEdited = CalendarPlan.planAdoption(pending, listOf(edited), emptySet())
        assertNull(onlyEdited.adopt)
        assertEquals(emptyList<EventMeta>(), onlyEdited.delete)
        assertEquals(1, onlyEdited.extraCopies)
    }

    /** TLC MergeFull: Remove must delete the linked row and exact copies, never a copy another app changed. */
    @Test
    fun theMergeFullTraceDeletesNothingButTheLinkedRow() {
        val linked = link(eventId = 10)
        val plan = CalendarPlan.planCopies(linked, keepId = null, found = listOf(row(10), row(11, text = "edited by the other app")))
        assertEquals(listOf(10L), ids(plan))
        assertEquals(1, plan.extraCopies)
        val sameTimesOnly = CalendarPlan.planCopies(linked, keepId = null, found = listOf(row(10), row(12, text = "x", zone = "UTC")))
        assertEquals(listOf(10L), ids(sameTimesOnly))
    }

    @Test
    fun adoptionPrefersTheCurrentIdThenTheLowestRowAndRemovesOnlyExactCopies() {
        val pending = link(state = LinkState.PENDING_INSERT, eventId = null)
        val plan = CalendarPlan.planAdoption(pending, listOf(row(5, uid = OLD_UID), row(7), row(6), row(8, text = "edited")), emptySet())
        assertEquals(6L, plan.adopt?.meta?.eventId)
        assertEquals(listOf(5L, 7L), plan.delete.map { it.eventId })
        assertEquals(1, plan.extraCopies)
        val older = CalendarPlan.planAdoption(pending, listOf(row(9, uid = OLD_UID), row(2, uid = OLD_UID)), emptySet())
        assertEquals(2L, older.adopt?.meta?.eventId)
    }

    @Test
    fun aLinkedEventThatMovedToAnotherOwnedCalendarIsAdoptedButAPendingOneIsNot() {
        val moved = row(3, calendar = OTHER_CALENDAR)
        val linked = CalendarPlan.planAdoption(link(), listOf(moved), setOf(OTHER_CALENDAR))
        assertEquals(3L, linked.adopt?.meta?.eventId)
        assertNull(CalendarPlan.planAdoption(link(), listOf(moved), emptySet()).adopt)
        assertNull(CalendarPlan.planAdoption(link(state = LinkState.PENDING_INSERT), listOf(moved), setOf(OTHER_CALENDAR)).adopt)
        val editedAndMoved = CalendarPlan.planAdoption(link(), listOf(row(3, calendar = OTHER_CALENDAR, text = "edited")), setOf(OTHER_CALENDAR))
        assertNull(editedAndMoved.adopt)
        assertEquals(1, editedAndMoved.extraCopies)
        assertTrue(CalendarPlan.moved(written, meta(1, calendar = OTHER_CALENDAR)))
        assertFalse(CalendarPlan.moved(written, meta(1)))
    }

    @Test
    fun aRowWithoutOurIdIsNeverAdoptedOrCounted() {
        val plan = CalendarPlan.planAdoption(link(), listOf(row(1, uid = "someone-else"), row(2, uid = null)), setOf(CALENDAR))
        assertNull(plan.adopt)
        assertEquals(0, plan.extraCopies)
        assertEquals(emptyList<EventMeta>(), plan.delete)
        assertNull(CalendarPlan.planAdoption(link(written = null), listOf(row(1)), emptySet()).adopt)
    }

    @Test
    fun aDifferenceInTheCalendarAppIsFlaggedButAMoveAloneIsNot() {
        assertFalse(CalendarPlan.changedInCalendar(written, row(1)))
        assertFalse(CalendarPlan.changedInCalendar(written, row(1, calendar = OTHER_CALENDAR)))
        assertTrue(CalendarPlan.changedInCalendar(written, row(1, text = "edited")))
        assertTrue(CalendarPlan.changedInCalendar(written, row(1, start = CalendarFixtures.START + 1)))
        assertTrue(CalendarPlan.changedInCalendar(written, row(1, end = CalendarFixtures.END + 1)))
        assertTrue(CalendarPlan.changedInCalendar(written, row(1, zone = "UTC")))
    }

    @Test
    fun zoneRulesChangeOnlyWhenTheAppointmentWasNotSavedSinceTheWrite() {
        assertTrue(CalendarPlan.zoneRulesChanged(written, 3, 3, CalendarFixtures.START + 3_600_000))
        assertFalse(CalendarPlan.zoneRulesChanged(written, 3, 3, CalendarFixtures.START))
        assertFalse(CalendarPlan.zoneRulesChanged(written, 2, 3, CalendarFixtures.START + 3_600_000))
        assertFalse(CalendarPlan.zoneRulesChanged(written, null, 3, CalendarFixtures.START + 3_600_000))
    }

    @Test
    fun aPushIsAutomaticOnlyWhenTheConsentedHashIsUnchanged() {
        assertEquals(PushDecision.AUTOMATIC, CalendarPlan.pushDecision(link(consented = "h"), "h"))
        assertEquals(PushDecision.CONFIRM, CalendarPlan.pushDecision(link(consented = "h"), "other"))
        assertEquals(PushDecision.CONFIRM, CalendarPlan.pushDecision(link(consented = null), "h"))
    }

    @Test
    fun reconcileTableOverStateGateAndConsent() {
        val expected = mapOf(
            LinkState.HANDED_OFF to (ReconcileStep.NOTHING to ReconcileStep.NOTHING),
            LinkState.GONE to (ReconcileStep.NOTHING to ReconcileStep.NOTHING),
            LinkState.PENDING_INSERT to (ReconcileStep.FINISH_INSERT to ReconcileStep.CONFIRM_TEXT),
            LinkState.PENDING_DELETE to (ReconcileStep.CHECK_DELETE to ReconcileStep.CHECK_DELETE),
            LinkState.STILL_IN_CALENDAR to (ReconcileStep.CHECK_DELETE to ReconcileStep.CHECK_DELETE),
            LinkState.LINKED to (ReconcileStep.RESOLVE to ReconcileStep.RESOLVE),
        )
        LinkState.entries.forEach { state ->
            DirectGate.entries.forEach { gate ->
                val same = CalendarPlan.reconcileStep(link(state = state, consented = "h"), gate, "h")
                val changed = CalendarPlan.reconcileStep(link(state = state, consented = "h"), gate, "other")
                val (whenSame, whenChanged) = checkNotNull(expected[state])
                if (gate == DirectGate.OPEN) {
                    assertEquals(whenSame, same, "$state")
                    assertEquals(whenChanged, changed, "$state")
                } else {
                    assertEquals(ReconcileStep.NOTHING, same, "$state $gate")
                    assertEquals(ReconcileStep.NOTHING, changed, "$state $gate")
                }
            }
        }
    }

    // Property: any set of rows

    private fun decode(code: Int, id: Long): EventRow {
        val uid = listOf(UID, OLD_UID, "someone-else", null)[code and 3]
        val calendar = if (code shr 2 and 1 == 0) CALENDAR else OTHER_CALENDAR
        val start = if (code shr 3 and 1 == 0) CalendarFixtures.START else CalendarFixtures.START + 1
        val end = if (code shr 4 and 1 == 0) CalendarFixtures.END else CalendarFixtures.END + 1
        val zone = if (code shr 5 and 1 == 0) CalendarFixtures.ZONE else "UTC"
        val text = listOf(TEXT, "edited", null, TEXT)[code shr 6 and 3]
        return row(id, text, uid, calendar, start, end, zone)
    }

    private fun rowsOf(codes: List<Int>) = codes.mapIndexed { index, code -> decode(code, index + 20L) }

    private val rowCodes = Arb.list(Arb.int(0..255), 0..8)

    @Test
    fun propertyOnlyExactCopiesCarryingOurIdAreEverDeleted(): Unit = runBlocking {
        checkAll(rowCodes, Arb.int(-1..30)) { codes, keep ->
            val rows = rowsOf(codes)
            val plan = CalendarPlan.planCopies(link(), keep.toLong().takeIf { it >= 0 }, rows)
            plan.delete.forEach { meta ->
                val source = rows.first { it.meta.eventId == meta.eventId }
                assertTrue(link().carries(meta.eventUid))
                assertTrue(CalendarPlan.isExactCopy(written, source))
                assertTrue(meta.eventId != keep.toLong())
            }
            val ours = rows.count { link().carries(it.meta.eventUid) && it.meta.eventId != keep.toLong() }
            assertEquals(ours, plan.delete.size + plan.extraCopies)
        }
    }

    @Test
    fun propertyAdoptionNeverTakesOrDeletesARowThatDiffers(): Unit = runBlocking {
        checkAll(rowCodes, Arb.int(0..1)) { codes, owned ->
            val rows = rowsOf(codes)
            val ownedCalendars = if (owned == 1) setOf(OTHER_CALENDAR) else emptySet()
            val plan = CalendarPlan.planAdoption(link(), rows, ownedCalendars)
            val chosen = plan.adopt
            if (chosen != null) {
                assertTrue(link().carries(chosen.meta.eventUid))
                val exact = CalendarPlan.isExactCopy(written, chosen)
                val moved = chosen.meta.calendarId in ownedCalendars && chosen.textHash == written.textHash
                assertTrue(exact || moved)
                assertFalse(plan.delete.any { it.eventId == chosen.meta.eventId })
            }
            plan.delete.forEach { meta -> assertTrue(CalendarPlan.isExactCopy(written, rows.first { it.meta.eventId == meta.eventId })) }
            assertFalse(CalendarPlan.planAdoption(link(state = LinkState.PENDING_INSERT), rows, ownedCalendars).adopt?.meta?.calendarId == OTHER_CALENDAR)
        }
    }

    @Test
    fun propertyAnAutomaticPushNeverHappensForChangedText(): Unit = runBlocking {
        checkAll(Arb.int(0..3), Arb.int(0..3)) { consented, current ->
            val decision = CalendarPlan.pushDecision(link(consented = "h$consented"), "h$current")
            assertEquals(consented == current, decision == PushDecision.AUTOMATIC)
        }
    }

    // Property: random user, other-app and storage events against both rules, TLC's NeverDestroyEditedCopy

    private class World(var rows: List<EventRow>, var linkedId: Long? = 10, var next: Long = 100)

    private fun apply(world: World, step: Int) {
        val link = link(eventId = world.linkedId)
        when (step) {
            0 -> world.rows = world.rows + row(world.next++)
            1 -> world.rows = world.rows + row(world.next++, text = "edited-${world.next}")
            2 -> world.rows = world.rows.map { if (it.meta.eventId == link.eventId) it.copy(textHash = "edited-by-person") else it }
            3 -> {
                world.rows = world.rows.map { it.copy(meta = it.meta.copy(eventId = it.meta.eventId + 1000)) }
                world.linkedId = null
            }
            4 -> world.rows = world.rows - world.rows.filter { it.meta.eventId == link.eventId }.toSet()
            5 -> mergeAndRemove(world, link, remove = false)
            else -> mergeAndRemove(world, link, remove = true)
        }
    }

    private fun mergeAndRemove(world: World, link: CalendarLink, remove: Boolean) {
        val deleted = if (remove) {
            val plan = CalendarPlan.planCopies(link, null, world.rows)
            plan.delete.map { it.eventId } + listOfNotNull(link.eventId)
        } else {
            val keep = world.rows.firstOrNull { it.meta.eventId == link.eventId }?.meta?.eventId
            CalendarPlan.planCopies(link, keep, world.rows).delete.map { it.eventId }
        }
        world.rows.filter { it.meta.eventId in deleted && it.meta.eventId != link.eventId }.forEach {
            assertTrue(CalendarPlan.isExactCopy(written, it), "an edited copy was deleted")
        }
        world.rows = world.rows.filterNot { it.meta.eventId in deleted }
    }

    @Test
    fun propertyNoSequenceOfEventsLetsAMergeOrARemoveDestroyAnEditedCopy(): Unit = runBlocking {
        checkAll(Arb.list(Arb.int(0..6), 1..14)) { steps ->
            val world = World(listOf(row(10)))
            steps.forEach { step -> apply(world, step) }
        }
    }

    private fun pending(tries: Int) = link(state = LinkState.PENDING_DELETE, tries = tries)

    @Test
    fun aProbeThatFindsNothingEvenDeletedIsAbsent() {
        assertEquals(Presence.ABSENT, CalendarPlan.presence(link(), emptyList(), emptyList()))
        // A copy that differs never keeps a link alive, deleted or not.
        val edited = listOf(row(2, text = "edited"), probeRow(3, deleted = true, start = CalendarFixtures.START + 1))
        assertEquals(Presence.ABSENT, CalendarPlan.presence(link(), emptyList(), edited))
        assertEquals(Presence.ABSENT, CalendarPlan.presence(link(), emptyList(), listOf(row(4, uid = "someone-else"))))
    }

    @Test
    fun onlySoftDeletedRowsMeanWaitingForSync() {
        assertEquals(Presence.SOFT_DELETED, CalendarPlan.presence(link(), listOf(probeRow(1, deleted = true)), emptyList()))
        assertEquals(Presence.SOFT_DELETED, CalendarPlan.presence(link(), emptyList(), listOf(probeRow(1, deleted = true))))
        assertEquals(Presence.SOFT_DELETED, CalendarPlan.presence(link(), listOf(probeRow(1, deleted = true)), listOf(probeRow(1, deleted = true))))
    }

    @Test
    fun aLiveExactRowIsLiveExactAndAnEditedLinkedRowIsLiveChanged() {
        assertEquals(Presence.LIVE_EXACT, CalendarPlan.presence(link(), listOf(row(1)), emptyList()))
        assertEquals(Presence.LIVE_EXACT, CalendarPlan.presence(link(), listOf(probeRow(1, deleted = true)), listOf(row(2))))
        assertEquals(Presence.LIVE_CHANGED, CalendarPlan.presence(link(), listOf(row(1, text = "edited")), emptyList()))
        assertEquals(Presence.LIVE_CHANGED, CalendarPlan.presence(link(), listOf(row(1), row(2, text = "edited")), emptyList()))
        assertEquals(Presence.LIVE_CHANGED, CalendarPlan.presence(link(written = null), listOf(row(1)), emptyList()))
    }

    @Test
    fun afterProbeFollowsTheSpecTable() {
        assertEquals(ProbeStep.FORGET, CalendarPlan.afterProbe(pending(1), Presence.ABSENT))
        assertEquals(ProbeStep.WAIT, CalendarPlan.afterProbe(pending(1), Presence.SOFT_DELETED))
        assertEquals(ProbeStep.DELETE, CalendarPlan.afterProbe(pending(0), Presence.LIVE_EXACT))
        assertEquals(ProbeStep.DELETE, CalendarPlan.afterProbe(pending(1), Presence.LIVE_EXACT))
        assertEquals(ProbeStep.STUCK, CalendarPlan.afterProbe(pending(CalendarPlan.MAX_TRIES), Presence.LIVE_EXACT))
        assertEquals(ProbeStep.STUCK_CHANGED, CalendarPlan.afterProbe(pending(0), Presence.LIVE_CHANGED))
        val stuck = link(state = LinkState.STILL_IN_CALENDAR, tries = 2)
        assertEquals(ProbeStep.FORGET, CalendarPlan.afterProbe(stuck, Presence.ABSENT))
        listOf(Presence.SOFT_DELETED, Presence.LIVE_EXACT, Presence.LIVE_CHANGED).forEach {
            assertEquals(ProbeStep.NOTHING, CalendarPlan.afterProbe(stuck, it))
        }
        assertEquals(ProbeStep.NOTHING, CalendarPlan.afterProbe(link(), Presence.LIVE_EXACT))
    }

    @Test
    fun propertyNoLiveRowIsEverForgottenAndTriesNeverExceedTheMaximum() = runBlocking {
        checkAll(Arb.int(0..5), Arb.int(0..3)) { tries, p ->
            val presence = Presence.entries[p]
            val step = CalendarPlan.afterProbe(pending(tries), presence)
            if (presence != Presence.ABSENT) assertTrue(step != ProbeStep.FORGET, "forgot a link while the event may exist")
            if (step == ProbeStep.DELETE) assertTrue(tries < CalendarPlan.MAX_TRIES)
            if (presence == Presence.LIVE_CHANGED) assertTrue(step != ProbeStep.DELETE, "deleted a row the person edited")
        }
    }
}
