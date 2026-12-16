package com.pirlruc.medsilo.calendar

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The debug-only pause hook: it holds at the armed step and nowhere else, and a missing file never holds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FileCalendarHookTest {
    private val file = File.createTempFile("calendar-step", null).also { it.delete() }

    @After
    fun tidy() {
        file.delete()
    }

    @Test
    fun everyStepNameEqualsAPointAndUnknownNamesAreNull() {
        assertEquals(CalendarPoints.ALL.toSet(), CalendarStep.entries.map { it.name }.toSet())
        assertNull(CalendarStep.named("NOT_A_STEP"))
        assertEquals(CalendarStep.AFTER_INSERT, CalendarStep.named("AFTER_INSERT"))
    }

    @Test
    fun aMissingFileOrAnotherStepNeverHolds() = runBlocking<Unit> {
        val hook = FileCalendarHook(file, pollMs = 5)
        withTimeout(2_000) { hook.at(CalendarPoints.AFTER_INSERT) }
        file.writeText("AFTER_COMMIT\n")
        withTimeout(2_000) { hook.at(CalendarPoints.AFTER_INSERT) }
        file.writeText("garbage")
        withTimeout(2_000) { hook.at(CalendarPoints.AFTER_INSERT) }
    }

    @Test
    fun theArmedStepHoldsUntilTheFileGoes() = runBlocking<Unit> {
        file.writeText(" AFTER_INSERT\n")
        val hook = FileCalendarHook(file, pollMs = 5)
        val passed = CompletableDeferred<Unit>()
        val held = async(Dispatchers.Default) {
            hook.at(CalendarPoints.AFTER_INSERT)
            passed.complete(Unit)
        }
        delay(100)
        assertTrue(!passed.isCompleted)
        file.delete()
        withTimeout(2_000) { held.await() }
        assertTrue(passed.isCompleted)
    }

    @Test
    fun theDefaultHookReadsTheFilesFolder() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val hook = defaultCalendarHook(context)
        assertTrue(hook is FileCalendarHook)
        File(context.filesDir, "calendar-step").delete()
        withTimeout(2_000) { hook.at(CalendarPoints.AFTER_PENDING) }
    }
}
