package io.github.mangi.eta.agent.voice.audio

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/** PCM16 单声道的短句端点；网络请求不参与采集，起音前保留 200 ms。 */
internal class SpeechPcmSegmenter {
    private val preRoll = ArrayDeque<ByteArray>()
    private var preRollBytes = 0
    private var utterance: ByteArrayOutputStream? = null
    private var voicedBytes = 0
    private var trailingBytes = 0
    private var silentBytes = 0
    private var totalBytes = 0
    private var closed = false
    private val pending = ByteArray(WINDOW_BYTES)
    private var pendingBytes = 0

    val shouldFinish: Boolean
        get() = totalBytes >= SpeechRecorder.MAX_BYTES || silentBytes >= IDLE_BYTES

    fun accept(pcm: ByteArray): List<ByteArray> {
        check(!closed)
        require(pcm.size % 2 == 0)
        val complete = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < pcm.size && !shouldFinish) {
            val count = minOf(WINDOW_BYTES - pendingBytes, pcm.size - offset)
            pcm.copyInto(pending, pendingBytes, offset, offset + count)
            pendingBytes += count
            offset += count
            if (pendingBytes == WINDOW_BYTES) {
                process(pending.copyOf(), complete)
                pendingBytes = 0
            }
        }
        return complete
    }

    /** 用户结束时仍交付最后一段有效语音；静音和短促噪声不构成请求。 */
    fun finish(): ByteArray? {
        if (closed) return null
        closed = true
        val complete = mutableListOf<ByteArray>()
        if (pendingBytes > 0 && !shouldFinish) process(pending.copyOf(pendingBytes), complete)
        pendingBytes = 0
        preRoll.clear()
        preRollBytes = 0
        return complete.firstOrNull() ?: takeUtterance()
    }

    private fun process(window: ByteArray, complete: MutableList<ByteArray>) {
        totalBytes += window.size
        val voiced = isVoiced(window)
        silentBytes = if (voiced) 0 else silentBytes + window.size
        if (utterance == null) {
            preRoll.addLast(window)
            preRollBytes += window.size
            while (preRollBytes > PRE_ROLL_BYTES) preRollBytes -= preRoll.removeFirst().size
            if (!voiced) return
            utterance = ByteArrayOutputStream().apply { preRoll.forEach(::write) }
            preRoll.clear()
            preRollBytes = 0
        } else {
            utterance!!.write(window)
        }
        if (voiced) {
            voicedBytes += window.size
            trailingBytes = 0
        } else {
            trailingBytes += window.size
        }
        if (trailingBytes >= ENDPOINT_BYTES) {
            takeUtterance()?.let(complete::add)
        }
    }

    private fun takeUtterance(): ByteArray? {
        val pcm = if (voicedBytes >= MIN_VOICED_BYTES) utterance?.toByteArray() else null
        utterance = null
        voicedBytes = 0
        trailingBytes = 0
        return pcm
    }

    private fun isVoiced(pcm: ByteArray): Boolean {
        var energy = 0.0
        for (index in pcm.indices step 2) {
            val sample = ((pcm[index].toInt() and 255) or (pcm[index + 1].toInt() shl 8)).toShort().toDouble()
            energy += sample * sample
        }
        return pcm.isNotEmpty() && sqrt(energy / (pcm.size / 2)) >= 350.0
    }

    companion object {
        const val ENDPOINT_SILENCE_MS = 600
        private const val BYTES_PER_MS = SpeechRecorder.RATE * 2 / 1000
        private const val WINDOW_BYTES = BYTES_PER_MS * 20
        private const val PRE_ROLL_BYTES = BYTES_PER_MS * 200
        private const val MIN_VOICED_BYTES = BYTES_PER_MS * 160
        private const val ENDPOINT_BYTES = BYTES_PER_MS * ENDPOINT_SILENCE_MS
        private const val IDLE_BYTES = BYTES_PER_MS * 10_000
    }
}
