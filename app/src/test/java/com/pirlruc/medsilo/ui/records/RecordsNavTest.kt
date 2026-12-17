package com.pirlruc.medsilo.ui.records

import androidx.lifecycle.ViewModel
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.ui.imports.ImportOrigin
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordsNavTest {
    private var next = 0

    private fun key(): String = "k${next++}"

    @Test
    fun pushPopAndRootStays() {
        val root = RecordsNav.start(key())
        val detail = RecordsNav.push(root, RecordsRoute.Detail("r1"), key())
        assertEquals(RecordsRoute.Detail("r1"), detail.last().route)
        assertEquals(root, RecordsNav.pop(detail))
        assertEquals(root, RecordsNav.pop(root))
    }

    @Test
    fun saveOfNewRecordOpensItsDetailAndSaveOfExistingCloses() {
        val root = RecordsNav.start(key())
        val creating = RecordsNav.push(root, RecordsRoute.Edit(null), key())
        val afterCreate = RecordsNav.saved(creating, "r9", "kd")
        assertEquals(listOf(RecordsRoute.List, RecordsRoute.Detail("r9")), afterCreate.map { it.route })
        val editing = RecordsNav.push(afterCreate, RecordsRoute.Edit("r9"), key())
        assertEquals(afterCreate, RecordsNav.saved(editing, "r9", key()))
        assertEquals(afterCreate, RecordsNav.saved(afterCreate, "r9", key()))
    }

    @Test
    fun closeRecordDropsEveryEntryOfThatRecord() {
        var stack = RecordsNav.start(key())
        stack = RecordsNav.push(stack, RecordsRoute.Detail("r1"), key())
        stack = RecordsNav.push(stack, RecordsRoute.Viewer("r1", "a1"), key())
        stack = RecordsNav.push(stack, RecordsRoute.LabReview("r1", null), key())
        stack = RecordsNav.push(stack, RecordsRoute.Edit("r1"), key())
        assertEquals(listOf(RecordsRoute.List), RecordsNav.closeRecord(stack, "r1").map { it.route })
        val other = RecordsNav.push(RecordsNav.start(key()), RecordsRoute.Detail("r2"), key())
        assertEquals(other, RecordsNav.closeRecord(other, "r1"))
        val onlyDetail = listOf(NavEntry("x", RecordsRoute.Detail("r1")))
        assertEquals(onlyDetail, RecordsNav.closeRecord(onlyDetail, "r1"))
    }

    @Test
    fun encodeDecodeRoundTripsEveryRoute(): Unit = runBlocking {
        val routes = listOf(RecordsRoute.Detail("r1"), RecordsRoute.Edit(null), RecordsRoute.Edit("r2"), RecordsRoute.Viewer("r3", "a3"), RecordsRoute.LabReview("r4", "a4"), RecordsRoute.LabReview("r5", null))
        checkAll(Arb.list(Arb.element(routes), 0..6)) { pushes ->
            var stack = RecordsNav.start(key())
            pushes.forEach { stack = RecordsNav.push(stack, it, key()) }
            assertEquals(stack, RecordsNav.decode(RecordsNav.encode(stack)) { "fresh" })
        }
    }

    @Test
    fun theAppointmentRoutesAndAVisitEditRoundTripAndHaveNoRecord() {
        val routes = listOf(
            RecordsRoute.Appointments,
            RecordsRoute.AppointmentDetail("p1"),
            RecordsRoute.AppointmentEdit(null),
            RecordsRoute.AppointmentEdit("p2"),
            RecordsRoute.CalendarSettings,
            RecordsRoute.Edit(null, fromAppointment = "p3"),
            RecordsRoute.Edit("r1", fromAppointment = null),
        )
        var stack = RecordsNav.start(key())
        routes.forEach { stack = RecordsNav.push(stack, it, key()) }
        assertEquals(stack, RecordsNav.decode(RecordsNav.encode(stack)) { "fresh" })
        assertEquals(stack.take(1) + stack.drop(1).filter { it.route is RecordsRoute.AppointmentRoute || (it.route as? RecordsRoute.Edit)?.recordId == null }, RecordsNav.closeRecord(stack, "r1"))
        val fresh = RecordsNav.start("fresh")
        listOf("a|appts|x", "a|appt", "a|appt-edit", "a|calendar|x", "a|edit|r1|b|c").forEach { line ->
            assertEquals(fresh, RecordsNav.decode(listOf("k|list", line)) { "fresh" })
        }
    }

    @Test
    fun anEditSavedBeforeVisitRecordsExistedStillDecodes() {
        assertEquals(
            listOf(NavEntry("k", RecordsRoute.List), NavEntry("e", RecordsRoute.Edit("r1"))),
            RecordsNav.decode(listOf("k|list", "e|edit|r1")) { "fresh" },
        )
    }

    @Test
    fun theTrendReadingAndImportRoutesRoundTripAndHaveNoRecord() {
        val routes = listOf(
            RecordsRoute.Trends,
            RecordsRoute.TrendDetail("glucose"),
            RecordsRoute.Readings,
            RecordsRoute.ReadingEdit(ReadingKind.GLUCOSE, null),
            RecordsRoute.ReadingEdit(ReadingKind.BLOOD_PRESSURE, "id-1"),
            RecordsRoute.Import(ImportOrigin.FILE),
            RecordsRoute.Import(ImportOrigin.HEALTH_CONNECT),
        )
        var stack = RecordsNav.start(key())
        routes.forEach { stack = RecordsNav.push(stack, it, key()) }
        assertEquals(stack, RecordsNav.decode(RecordsNav.encode(stack)) { "fresh" })
        assertEquals(stack, RecordsNav.closeRecord(stack, "r1"))
        val fresh = RecordsNav.start("fresh")
        listOf("a|reading|NOPE|", "a|import|NOPE", "a|trend", "a|trends|x", "a|readings|x", "a|reading|GLUCOSE").forEach { line ->
            assertEquals(fresh, RecordsNav.decode(listOf("k|list", line)) { "fresh" })
        }
    }

    @Test
    fun theMedicationRoutesRoundTripCarryIdsOnlyAndHaveNoRecord() {
        val routes = listOf(
            RecordsRoute.Medications,
            RecordsRoute.MedicationEdit(null),
            RecordsRoute.MedicationEdit("m1"),
            RecordsRoute.ScheduleEdit("m1", null),
            RecordsRoute.ScheduleEdit("m1", "s1"),
            RecordsRoute.Today,
            RecordsRoute.DoseHistory("m1"),
            RecordsRoute.Stock("m1"),
        )
        var stack = RecordsNav.start(key())
        routes.forEach { stack = RecordsNav.push(stack, it, key()) }
        assertEquals(stack, RecordsNav.decode(RecordsNav.encode(stack)) { "fresh" })
        assertEquals(stack, RecordsNav.closeRecord(stack, "m1"))
        val fresh = RecordsNav.start("fresh")
        listOf("a|meds|x", "a|med", "a|schedule|m1", "a|today|x", "a|history", "a|stock").forEach { line ->
            assertEquals(fresh, RecordsNav.decode(listOf("k|list", line)) { "fresh" })
        }
    }

    @Test
    fun replaceTopSwapsTheTopEntryButNeverTheRoot() {
        val root = RecordsNav.start("root")
        val edit = RecordsNav.push(root, RecordsRoute.MedicationEdit(null), "k1")
        val replaced = RecordsNav.replaceTop(edit, RecordsRoute.MedicationEdit("m1"), "k2")
        assertEquals(listOf(root.single(), NavEntry("k2", RecordsRoute.MedicationEdit("m1"))), replaced)
        assertEquals(root + NavEntry("k3", RecordsRoute.Medications), RecordsNav.replaceTop(root, RecordsRoute.Medications, "k3"))
    }

    @Test
    fun decodeFallsBackToAFreshStack() {
        val fresh = RecordsNav.start("fresh")
        assertEquals(fresh, RecordsNav.decode(emptyList()) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|detail|r1")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list", "b|detail")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list", "b|edit")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list", "b|viewer|r1")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list", "b|lab|r1")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list|x")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a")) { "fresh" })
        assertEquals(fresh, RecordsNav.decode(listOf("a|list", "b|unknown|r")) { "fresh" })
    }

    internal class Probe : ViewModel() {
        var cleared = false

        override fun onCleared() {
            cleared = true
        }
    }

    private fun probe(owner: androidx.lifecycle.ViewModelStoreOwner): Probe = androidx.lifecycle.ViewModelProvider(owner)[Probe::class.java]

    @Test
    fun storesSurviveWithinASessionAndClearOnSwitchOrPop() {
        val stores = RecordsStores()
        val sessionA = Any()
        val owner = stores.owner(sessionA, "e1")
        val probe = probe(owner)
        assertSame(owner.viewModelStore, stores.owner(sessionA, "e1").viewModelStore)
        stores.owner(sessionA, "e2")
        assertEquals(2, stores.size)
        stores.retain(listOf("e2"))
        assertTrue(probe.cleared)
        assertEquals(1, stores.size)
        val second = probe(stores.owner(sessionA, "e2"))
        val fresh = stores.owner(Any(), "e2")
        assertTrue(second.cleared)
        assertNotSame(owner.viewModelStore, fresh.viewModelStore)
        val third = probe(fresh)
        stores.retain(listOf("e2"))
        assertFalse(third.cleared)
    }

    @Test
    fun textMapsEveryEnum() {
        assertEquals(RecordType.entries.size, RecordType.entries.map(RecordsText::type).toSet().size)
        assertEquals(RecordIssue.entries.size, RecordIssue.entries.map(RecordsText::issue).toSet().size)
        assertEquals(ImportFailure.entries.size, ImportFailure.entries.map(RecordsText::importFailure).toSet().size)
        assertEquals(TextRes(R.string.import_failed_too_large, 50L), RecordsText.importFailure(ImportFailure.TOO_LARGE))
        val notices = listOf(
            DetailNotice.Added(false),
            DetailNotice.Added(true),
            DetailNotice.ImportFailed(ImportFailure.NO_SPACE),
            DetailNotice.DeleteFailed,
            DetailNotice.CameraUnavailable,
        )
        assertEquals(
            listOf(R.string.import_added, R.string.import_duplicate, R.string.import_failed_no_space, R.string.delete_failed, R.string.camera_unavailable),
            notices.map { RecordsText.notice(it).id },
        )
        assertEquals("Mar 4, 2026", RecordsText.day(RecordSamples.DAY, Locale.US))
    }

    @Test
    fun pickerOffersEveryAllowedType() {
        assertEquals(listOf("application/pdf", "image/jpeg", "image/png", "image/heif"), PICKER_TYPES.toList())
    }

    @Test
    fun launchExternalMarksAndUnmarksExternalUi() {
        val calls = mutableListOf<String>()
        launchExternal({ calls += "external:$it" }, { calls += "launch" }) { calls += "failed" }
        launchExternal({ calls += "external:$it" }, { throw android.content.ActivityNotFoundException() }) { calls += "failed" }
        assertEquals(listOf("external:true", "launch", "external:true", "external:false", "failed"), calls)
    }
}
