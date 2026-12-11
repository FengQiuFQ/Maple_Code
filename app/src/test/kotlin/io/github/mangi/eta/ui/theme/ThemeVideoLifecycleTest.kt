package io.github.mangi.eta.ui.theme

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ThemeVideoLifecycleTest {
    @Test
    fun coveredPageStopsVideoAndResumeRestartsIt() {
        val owner = Owner()
        var playing = false
        val observer = observeThemeVideoPlayback(owner.lifecycle) { playing = it }
        owner.registry.currentState = Lifecycle.State.STARTED
        assertFalse(playing)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(playing)
        owner.registry.currentState = Lifecycle.State.STARTED
        assertFalse(playing)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(playing)
        owner.registry.currentState = Lifecycle.State.DESTROYED
        assertFalse(playing)
        owner.registry.removeObserver(observer)
    }

    @Test
    fun attachingToAnAlreadyResumedPageStartsPlayback() {
        val owner = Owner()
        owner.registry.currentState = Lifecycle.State.RESUMED
        var playing = false
        val observer = observeThemeVideoPlayback(owner.lifecycle) { playing = it }
        assertTrue(playing)
        owner.registry.removeObserver(observer)
    }

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
}
