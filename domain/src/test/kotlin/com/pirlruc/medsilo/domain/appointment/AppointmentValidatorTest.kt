package com.pirlruc.medsilo.domain.appointment

import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppointmentValidatorTest {
    private val draft = AppointmentDraft(AppointmentFixtures.timed())

    private fun issues(d: AppointmentDraft) = AppointmentValidator.check(AppointmentValidator.clean(d))

    @Test
    fun aPlainDraftHasNoIssues() {
        assertTrue(issues(draft).isEmpty())
        assertTrue(issues(draft.copy(time = AppointmentTime.AllDay(LocalDate.of(2026, 1, 1), AppointmentFixtures.lisbon))).isEmpty())
    }

    @Test
    fun cleaningTrimsNormalizesAndNullsBlankText() {
        val cleaned = AppointmentValidator.clean(
            draft.copy(reason = "  Café  ", provider = "   ", place = "", prepNotes = "a\r\nb", share = EventShare(ownTitle = "  ")),
        )
        assertEquals("Café", cleaned.reason)
        assertNull(cleaned.provider)
        assertNull(cleaned.place)
        assertEquals("a\nb", cleaned.prepNotes)
        assertNull(cleaned.share.ownTitle)
    }

    @Test
    fun everyTextHasItsLimit() {
        val limits = mapOf(
            AppointmentIssue.REASON_INVALID to { n: Int -> draft.copy(reason = "x".repeat(n)) },
            AppointmentIssue.PROVIDER_INVALID to { n: Int -> draft.copy(provider = "x".repeat(n)) },
            AppointmentIssue.PLACE_INVALID to { n: Int -> draft.copy(place = "x".repeat(n)) },
            AppointmentIssue.NOTES_INVALID to { n: Int -> draft.copy(prepNotes = "x".repeat(n)) },
            AppointmentIssue.OWN_TITLE_INVALID to { n: Int -> draft.copy(share = EventShare(ownTitle = "x".repeat(n))) },
        )
        val max = mapOf(
            AppointmentIssue.REASON_INVALID to AppointmentValidator.MAX_REASON,
            AppointmentIssue.PROVIDER_INVALID to AppointmentValidator.MAX_PROVIDER,
            AppointmentIssue.PLACE_INVALID to AppointmentValidator.MAX_PLACE,
            AppointmentIssue.NOTES_INVALID to AppointmentValidator.MAX_NOTES,
            AppointmentIssue.OWN_TITLE_INVALID to AppointmentValidator.MAX_OWN_TITLE,
        )
        limits.forEach { (issue, make) ->
            assertTrue(issues(make(max.getValue(issue))).isEmpty())
            assertEquals(setOf(issue), issues(make(max.getValue(issue) + 1)))
        }
    }

    @Test
    fun controlCharactersAreRefusedAndOnlyTheNotesMayHoldNewlines() {
        assertEquals(setOf(AppointmentIssue.REASON_INVALID), issues(draft.copy(reason = "a\nb")))
        assertEquals(setOf(AppointmentIssue.PLACE_INVALID), issues(draft.copy(place = "a\u0007")))
        assertTrue(issues(draft.copy(prepNotes = "line one\nline two")).isEmpty())
        assertEquals(setOf(AppointmentIssue.NOTES_INVALID), issues(draft.copy(prepNotes = "a\tb")))
    }

    @Test
    fun timeBoundsAreChecked() {
        val zone = AppointmentFixtures.lisbon
        val day = LocalDate.of(2026, 1, 1)
        assertEquals(setOf(AppointmentIssue.DATE_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.AllDay(LocalDate.of(1899, 12, 31), zone))))
        assertEquals(setOf(AppointmentIssue.DATE_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.AllDay(LocalDate.of(2101, 1, 1), zone))))
        assertEquals(setOf(AppointmentIssue.MINUTE_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.Timed(day, 1440, 30, zone))))
        assertEquals(setOf(AppointmentIssue.MINUTE_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.Timed(day, -1, 30, zone))))
        assertEquals(setOf(AppointmentIssue.DURATION_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.Timed(day, 0, 4, zone))))
        assertEquals(setOf(AppointmentIssue.DURATION_OUT_OF_RANGE), issues(draft.copy(time = AppointmentTime.Timed(day, 0, 1441, zone))))
        assertTrue(issues(draft.copy(time = AppointmentTime.Timed(day, 1439, 1440, zone))).isEmpty())
        assertTrue(issues(draft.copy(time = AppointmentTime.Timed(day, 0, 5, zone))).isEmpty())
    }

    @Test
    fun onlyRegionZonesAreAccepted() {
        val day = LocalDate.of(2026, 1, 1)
        assertEquals(setOf(AppointmentIssue.ZONE_INVALID), issues(draft.copy(time = AppointmentTime.AllDay(day, ZoneOffset.ofHours(1)))))
        assertEquals(setOf(AppointmentIssue.ZONE_INVALID), issues(draft.copy(time = AppointmentTime.AllDay(day, ZoneId.of("UTC+01:00")))))
        assertTrue(issues(draft.copy(time = AppointmentTime.AllDay(day, ZoneId.of("UTC")))).isEmpty())
        assertEquals(ZoneId.of("Europe/Lisbon"), AppointmentValidator.parseZone("Europe/Lisbon"))
        assertNull(AppointmentValidator.parseZone("Mars/Base"))
        assertNull(AppointmentValidator.parseZone("+01:00"))
        assertNull(AppointmentValidator.parseZone(""))
    }

    @Test
    fun cleaningIsIdempotentForAnyText(): Unit = runBlocking {
        checkAll(Arb.string(0..40), Arb.string(0..40)) { a, b ->
            val once = AppointmentValidator.clean(draft.copy(reason = a, provider = b))
            assertEquals(once, AppointmentValidator.clean(once))
        }
    }
}
