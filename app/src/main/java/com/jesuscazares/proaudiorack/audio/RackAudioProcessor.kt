package com.jesuscazares.proaudiorack.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.jesuscazares.proaudiorack.dsp.DspChain
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Inserta la cadena DSP en ExoPlayer: PCM16 de entrada, float32 interno, PCM16 de salida. */
class RackAudioProcessor : BaseAudioProcessor() {
    private var chain: DspChain? = null
    private var left = FloatArray(4096)
    private var right = FloatArray(4096)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        // Más de 2 canales: el procesador se desactiva y el audio pasa sin tocar.
        return if (inputAudioFormat.channelCount <= 2) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * channels)
        if (frames == 0) return
        if (left.size < frames) {
            left = FloatArray(frames)
            right = FloatArray(frames)
        }
        for (i in 0 until frames) {
            left[i] = inputBuffer.short / 32768f
            right[i] = if (channels == 2) inputBuffer.short / 32768f else left[i]
        }
        val dsp = chain?.takeIf { it.sampleRate == inputAudioFormat.sampleRate }
            ?: DspChain(inputAudioFormat.sampleRate).also { chain = it }
        dsp.process(left, right, frames, RackStore.audioParams)

        val out = replaceOutputBuffer(frames * 2 * channels)
        for (i in 0 until frames) {
            if (channels == 2) {
                out.putShort(toShort(left[i]))
                out.putShort(toShort(right[i]))
            } else {
                out.putShort(toShort((left[i] + right[i]) * 0.5f))
            }
        }
        out.flip()
    }

    override fun onReset() {
        chain = null
    }
}

fun toShort(x: Float): Short = (x * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
