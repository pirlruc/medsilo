package com.pirlruc.medsilo.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class UiTextTest {
    @Test
    fun absentResourcesUseTheEnglishFallback() {
        val text = UiText()
        assertEquals("About MedSilo", text.get(R.string.about_title, "About MedSilo"))
        assertEquals(
            "Too many attempts. Try again in 3 second(s).",
            text.get(R.string.lock_too_many, "Too many attempts. Try again in %1\$d second(s).", 3),
        )
    }

    @Test
    fun resourcesReplaceTheFallback() {
        val resources = ApplicationProvider.getApplicationContext<Application>().resources
        val text = UiText(resources)
        assertEquals("About MedSilo", text.get(R.string.about_title, "unused"))
        assertEquals(
            "Too many attempts. Try again in 3 second(s).",
            text.get(R.string.lock_too_many, "unused", 3),
        )
    }
}
