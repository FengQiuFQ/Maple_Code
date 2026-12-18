package io.github.mangi.eta.agent.runtime.ipc

import android.app.Application
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Parcel
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.ProviderTypes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34, 36], application = Application::class)
class AgentRuntimeSteeringWireTest {
    @Test
    fun imageOnlySteeringTransfersOriginalImagesAndPreviewsThroughIndependentDescriptors() {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.cacheDir, "steering-original.png")
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        // Keep this case about independent image fd ownership. Robolectric dup() reopens paths
        // and cannot duplicate an unlinked text fd; large previews are covered in the next case.
        val previews = listOf("data:image/png;base64,aW1hZ2U=", "data:image/png;base64,cHJldmlldw==")
        val images = listOf(
            AgentModelClient.ModelImage(file.absolutePath, "image/png", file.length().toInt()),
            AgentModelClient.ModelImage("https://example.invalid/attachment.png", "image/png", 0),
        )
        var incoming: AgentRuntimeWire.IncomingSteerRequest? = null
        val receiver = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                incoming = AgentRuntimeWire.incomingSteerRequestFromBundle(msg.data)
            }
        })
        try {
            AgentRuntimeImageTransfer.prepare(context, images).use { prepared ->
                val bundle = AgentRuntimeWire.steerBundle(
                    "run-images", "", context.cacheDir, prepared.images, "queue-images", previews,
                )
                assertTrue(parcelBytes(bundle) < 32 * 1024)
                AgentWireText.send(receiver, Message.obtain(null, AgentRuntimeWire.MSG_STEER).apply { data = bundle })
            }
            // 同进程 Messenger 也要保持接收端独立的 fd 所有权；发送端此时已经释放全部 fd。
            ShadowLooper.idleMainLooper()
            assertNotNull(incoming)
            val request = AgentRuntimeImageTransfer.materializeSteer(requireNotNull(incoming), ProviderTypes.OPENAI_COMPATIBLE)
            assertEquals("", request.text)
            assertEquals("queue-images", request.clientMessageId)
            assertEquals(previews, request.displayImageReferences)
            assertEquals(2, request.images.size)
            assertEquals(320, request.images[0].width)
            assertEquals(240, request.images[0].height)
            assertTrue(request.images[0].reference.startsWith("data:image/"))
            assertEquals(images[1].reference, request.images[1].reference)
        } finally {
            incoming?.close()
            file.delete()
        }
    }

    @Test
    fun supplementEventKeepsImagesAndIdentityAcrossIpcAndRecoveryJson() {
        val context = RuntimeEnvironment.getApplication()
        val event = AgentEvent.UserSupplementReceived(2, "a".repeat(20_000), listOf(largePreview()), "queue-2",
            sentAtMillis = 1_798_000_123_456L)
        val bundle = AgentRuntimeWire.eventToBundle(event, context.cacheDir)
        try {
            assertTrue(parcelBytes(bundle) < 32 * 1024)
            assertEquals(event, AgentRuntimeWire.eventFromBundle(bundle))
            assertEquals(event, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(event)))
        } finally {
            AgentWireText.close(bundle)
        }
    }

    @Test
    fun legacySupplementEventWithoutATimeKeepsItsTimestampUnknown() {
        val event = AgentEvent.UserSupplementReceived(1, "Legacy supplement")
        val bundle = AgentRuntimeWire.eventToBundle(event)
        bundle.remove("sentAtMillis")
        assertEquals(event, AgentRuntimeWire.eventFromBundle(bundle))
    }

    @Test
    fun completedImageSupplementsStayOutsideTheBinderPayload() {
        val context = RuntimeEnvironment.getApplication()
        val payload = AgentUiHandoffPayload("conversation", supplements = listOf(
            AgentUiHandoffPayload.Supplement(1, "", 1L, listOf(largePreview())),
        ))
        val completed = AgentRuntimeWire.CompletedRun(
            AgentRuntimeWire.EntryHandoff("run", AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE, payload.toJson()),
            AgentRuntimeWire.RunResult("run", true, "done"), 1L,
        )
        val bundle = AgentRuntimeWire.completedRunsToBundle(listOf(completed), context.cacheDir)
        try {
            assertTrue(parcelBytes(bundle) < 32 * 1024)
            val restored = AgentRuntimeWire.completedRunsFromBundle(bundle).single()
            assertEquals(completed.handoff, restored.handoff)
            assertEquals(payload, AgentUiHandoffPayload.from(restored.handoff.payload))
        } finally {
            AgentWireText.close(bundle)
        }
    }

    private fun largePreview(): String = "data:image/jpeg;base64," + "A".repeat(600_000)

    private fun parcelBytes(bundle: Bundle): Int {
        val parcel = Parcel.obtain()
        return try {
            bundle.writeToParcel(parcel, 0)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }
}
