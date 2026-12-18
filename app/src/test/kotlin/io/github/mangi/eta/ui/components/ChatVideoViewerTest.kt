package io.github.mangi.eta.ui.components

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ChatVideoViewerTest {
    @Test
    fun explicitVideoLinksSupportCaseQueryAndEncodedNamesWithoutAProbe() {
        listOf(
            "https://cdn.example/video.mp4",
            "https://cdn.example/VIDEO.WEBM?sig=abc#preview",
            "https://cdn.example/My%20Video.mov?download=1",
            "http://localhost:8080/preview.m4v",
        ).forEach { url -> assertEquals(url, ChatVideoLinks.remoteUrl(url)) }
    }

    @Test
    fun nonVideoAndNonHttpLinksKeepTheirExistingRoute() {
        listOf(
            "https://example.com/watch?v=video.mp4",
            "https://example.com/notes.md",
            "https://example.com/video.mp4/notes",
            "file:///sdcard/video.mp4",
            "content://other.provider/video.mp4",
            "javascript:video.mp4",
            "https://user:token@example.com/video.mp4",
            "//example.com/video.mp4",
            "https:///video.mp4",
        ).forEach { url -> assertNull(url, ChatVideoLinks.remoteUrl(url)) }
    }

    @Test
    fun stagedVideoRequestsOnlyAcceptTheAppsFileProvider() {
        val context = RuntimeEnvironment.getApplication() as Context
        assertFalse(ChatVideoPreviewRequests.openStaged(context, Uri.parse("file:///sdcard/video.mp4"), "video.mp4"))
        assertFalse(ChatVideoPreviewRequests.openStaged(context, Uri.parse("content://other.provider/video.mp4"), "video.mp4"))
    }

    @Test
    fun requestReplacementAndDismissAreDeliveredToTheSingleHost() = runBlocking {
        val received = mutableListOf<ChatVideoPreviewRequest?>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            ChatVideoPreviewRequests.events.collect { received += it }
        }
        try {
            assertTrue(ChatVideoPreviewRequests.openRemote("https://example.com/first.mp4"))
            assertTrue(ChatVideoPreviewRequests.openRemote("https://example.com/second.webm"))
            ChatVideoPreviewRequests.dismiss()
            kotlinx.coroutines.yield()

            assertEquals(listOf("first.mp4", "second.webm", null), received.map { it?.title })
            assertTrue(received[0]!!.id < received[1]!!.id)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun backgroundingPausesAndResumeRestoresForegroundPermission() {
        val owner = Owner()
        var active = false
        val observer = observeChatVideoPlayback(owner.lifecycle) { active = it }
        owner.registry.currentState = Lifecycle.State.STARTED
        assertFalse(active)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(active)
        owner.registry.currentState = Lifecycle.State.STARTED
        assertFalse(active)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(active)
        owner.registry.currentState = Lifecycle.State.DESTROYED
        assertFalse(active)
        owner.registry.removeObserver(observer)
    }

    @Test
    fun elapsedTimeClampsNegativeAndKeepsMinutes() {
        assertEquals("0:00", videoTime(-1))
        assertEquals("1:05", videoTime(65_999))
        assertEquals("61:00", videoTime(3_660_000))
    }

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
}
