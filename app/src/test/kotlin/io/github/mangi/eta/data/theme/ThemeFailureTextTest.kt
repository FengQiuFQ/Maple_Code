package io.github.mangi.eta.data.theme

import android.app.Application
import io.github.mangi.eta.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ThemeFailureTextTest {
    @Test
    fun lookupFailureIncludesItsCategoryAndThemeId() {
        val context = RuntimeEnvironment.getApplication()
        val failure = ThemeStoreException(ThemeFailureReason.NOT_FOUND, "d0cfd36203c90a16")
        assertEquals(context.getString(
            R.string.theme_failure_with_detail,
            context.getString(R.string.theme_failure_not_found),
            "d0cfd36203c90a16",
        ), failure.describe(context))
    }

    @Test
    fun blankDetailShowsTheFailureCategoryRatherThanAnEmptyReason() {
        val context = RuntimeEnvironment.getApplication()
        val failure = ThemeStoreException(ThemeFailureReason.CHECKSUM_MISMATCH, "  ")
        assertEquals(context.getString(R.string.theme_failure_checksum_mismatch), failure.describe(context))
    }

    @Test
    fun everyFailureReasonHasALocalizedMessage() {
        val context = RuntimeEnvironment.getApplication()
        ThemeFailureReason.entries.forEach { reason ->
            assertTrue(context.getString(reason.messageRes()).isNotBlank())
        }
    }
}
