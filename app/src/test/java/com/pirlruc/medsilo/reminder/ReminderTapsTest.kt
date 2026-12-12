package com.pirlruc.medsilo.reminder

import android.content.Intent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReminderTapsTest {
    private fun tap(alias: String?): Intent = Intent().apply { alias?.let { putExtra(ReminderIntents.EXTRA_ALIAS, it) } }

    @Test
    fun theAliasExtraWaitsForTheCollectorAndTheNewestWins() = runBlocking {
        val taps = ReminderTaps()
        taps.offer(tap("aaaa"))
        taps.offer(tap("bbbb"))
        assertEquals("bbbb", taps.aliases.first())
    }

    @Test
    fun onlyTheAliasExtraIsReadAndOtherIntentsAreIgnored() = runBlocking {
        val taps = ReminderTaps()
        taps.offer(null)
        taps.offer(tap(null))
        taps.offer(Intent().putExtra("personId", "lisa").setData(android.net.Uri.parse("medsilo-open://aaaa/1")))
        taps.offer(tap("cccc"))
        assertEquals("cccc", taps.aliases.first())
    }
}
