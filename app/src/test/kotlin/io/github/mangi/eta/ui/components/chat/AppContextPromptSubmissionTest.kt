package io.github.mangi.eta.ui.components.chat

import android.app.Application
import io.github.mangi.eta.agent.phone.PhoneControlSettings
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AppContextPromptSubmissionTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val app = AttachedApp("Notes", "fixture.notes", "1", 1)

    @Before
    fun setUp() {
        PhoneControlSettingsStore.update(context) { PhoneControlSettings() }
    }

    @Test
    fun restoredPhoneMarkerIsNotSubmittedWhenControlIsOff() {
        val draft = AppContextPromptCodec.append("Read notes", listOf(app), phoneControl = true)
        val parsed = AppContextPromptCodec.parse(draft)

        val submitted = AppContextPromptCodec.parse(
            AppContextPromptCodec.appendForSubmission(context, parsed.request, parsed.apps, parsed.phoneControl),
        )

        assertEquals(AppContextPromptCodec.Parsed("Read notes", listOf(app), phoneControl = false), submitted)
        assertEquals(true, AppContextPromptCodec.parse(draft).phoneControl)
    }

    @Test
    fun submissionReadsTheSwitchAgainAfterTheMarkerWasSelected() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        assertEquals(true, submittedPhoneControl())

        PhoneControlSettingsStore.update(context) { it.copy(enabled = false) }
        assertEquals(false, submittedPhoneControl())
    }

    @Test
    fun enablingControlDoesNotAddAnUnselectedMarker() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }

        val submitted = AppContextPromptCodec.appendForSubmission(context, "Hello", emptyList(), phoneControl = false)

        assertEquals("Hello", submitted)
    }

    private fun submittedPhoneControl(): Boolean = AppContextPromptCodec.parse(
        AppContextPromptCodec.appendForSubmission(context, "Read notes", emptyList(), phoneControl = true),
    ).phoneControl
}
