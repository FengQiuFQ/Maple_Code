package io.github.mangi.eta.agent.voice.audio

import org.junit.Assert.*
import org.junit.Test

class SpeechPcmSegmenterTest {
    @Test fun pauseCompletesARealUtteranceAndKeepsItsOnset() {
        val endpoint = SpeechPcmSegmenter()
        endpoint.accept(pcm(100, 0))
        val voice = pcm(240, 2_000)
        assertTrue(endpoint.accept(voice).isEmpty())
        assertTrue(endpoint.accept(pcm(340, 0)).isEmpty())
        val segment = endpoint.accept(pcm(20, 0)).single()
        assertArrayEquals(voice, segment.copyOfRange(100 * 32, (100 + 240) * 32))
        assertEquals((100 + 240 + 360) * 32, segment.size)
        assertNull(endpoint.finish())
    }

    @Test fun finishFlushesOnlyTheUncommittedUtteranceOnce() {
        val endpoint = SpeechPcmSegmenter()
        val first = pcm(200, 1_500)
        val second = pcm(300, 2_500)
        assertEquals(1, endpoint.accept(first + pcm(360, 0)).size)
        assertTrue(endpoint.accept(second).isEmpty())
        assertArrayEquals(second, endpoint.finish())
        assertNull(endpoint.finish())
    }

    @Test fun silenceAndShortNoiseNeverBecomeRequests() {
        val endpoint = SpeechPcmSegmenter()
        assertTrue(endpoint.accept(pcm(1_000, 0)).isEmpty())
        assertTrue(endpoint.accept(pcm(60, 3_000) + pcm(600, 0)).isEmpty())
        assertNull(endpoint.finish())
    }

    @Test fun longInitialSilenceIsBounded() {
        val endpoint = SpeechPcmSegmenter()
        assertTrue(endpoint.accept(pcm(12_000, 0)).isEmpty())
        assertTrue(endpoint.accept(pcm(120, 165)).isEmpty())
        assertEquals(1, endpoint.accept(pcm(360, 0)).size)
        assertNull(endpoint.finish())
    }

    @Test fun continuousSpeechBoundsEachSegmentWithoutStoppingTheMic() {
        val endpoint = SpeechPcmSegmenter()
        val all = pcm(60_200, 1_500)
        val segments = endpoint.accept(all)
        val tail = endpoint.finish()
        assertEquals(SpeechRecorder.MAX_BYTES, segments.single().size)
        assertArrayEquals(all, segments.single() + requireNotNull(tail))
    }

    @Test fun irregularPcmChunksStillPreserveSpeechAndCloseAtThePause() {
        val endpoint = SpeechPcmSegmenter()
        val voice = pcm(300, 1_500)
        val source = voice + pcm(360, 0)
        val complete = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < source.size) {
            val end = minOf(offset + 946, source.size)
            complete += endpoint.accept(source.copyOfRange(offset, end))
            offset = end
        }
        assertArrayEquals(source, complete.single())
        assertNull(endpoint.finish())
    }

    @Test fun quietSpeechOverBackgroundAndAnInternalPauseStaysTogether() {
        val endpoint = SpeechPcmSegmenter()
        assertTrue(endpoint.accept(pcm(2_000, 75)).isEmpty())
        assertTrue(endpoint.accept(pcm(120, 190) + pcm(240, 80) + pcm(120, 210)).isEmpty())
        assertEquals(1, endpoint.accept(pcm(360, 75)).size)
        assertNull(endpoint.finish())
    }

    @Test fun steadyFanNoiseDoesNotPreventTheNextUtteranceFromEnding() {
        val endpoint = SpeechPcmSegmenter()
        assertTrue(endpoint.accept(pcm(1_500, 210)).isEmpty())
        assertTrue(endpoint.accept(pcm(240, 850)).isEmpty())
        val speech = endpoint.accept(pcm(360, 210)).single()
        assertTrue(speech.size <= (200 + 240 + 360) * 32)
        assertTrue(endpoint.accept(pcm(1_500, 210)).isEmpty())
        assertNull(endpoint.finish())
    }

    private fun pcm(ms: Int, amplitude: Int): ByteArray = ByteArray(ms * 32).also { bytes ->
        for (index in bytes.indices step 2) {
            bytes[index] = amplitude.toByte()
            bytes[index + 1] = (amplitude shr 8).toByte()
        }
    }
}
