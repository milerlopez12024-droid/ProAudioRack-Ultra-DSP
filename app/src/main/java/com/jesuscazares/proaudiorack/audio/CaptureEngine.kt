package com.jesuscazares.proaudiorack.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.os.Process
import com.jesuscazares.proaudiorack.dsp.DspChain
import com.jesuscazares.proaudiorack.dsp.Telemetry
import kotlin.math.abs
import kotlin.math.max

/** Captura el audio de otras apps, lo procesa y lo reproduce. PCM16 en entrada y salida. */
class CaptureEngine(private val projection: MediaProjection, private val alarmOutput: Boolean) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var rate = 48000

    @SuppressLint("MissingPermission")
    private fun open(sampleRate: Int): Boolean {
        var r: AudioRecord? = null
        var t: AudioTrack? = null
        try {
            val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid()) // sin esto se retroalimenta
                .build()
            val inMin = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val outMin = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            if (inMin <= 0 || outMin <= 0) return false
            r = AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(inMin * 2, 4096))
                .setAudioPlaybackCaptureConfig(capture)
                .build()
            t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(if (alarmOutput) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(outMin * 2, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (r.state != AudioRecord.STATE_INITIALIZED || t.state != AudioTrack.STATE_INITIALIZED) {
                r.release()
                t.release()
                return false
            }
            record = r
            track = t
            rate = sampleRate
            return true
        } catch (e: Exception) {
            r?.release()
            t?.release()
            return false
        }
    }

    fun start(): Boolean {
        if (!open(48000) && !open(44100)) return false
        running = true
        thread = Thread({ loop() }, "rack-capture").also { it.start() }
        return true
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val r = record ?: return
        val t = track ?: return
        val chain = DspChain(rate)
        val pcm = ShortArray(DspChain.BLOCK * 2)
        val left = FloatArray(DspChain.BLOCK)
        val right = FloatArray(DspChain.BLOCK)
        var silentFrames = 0
        var reported = ""
        try {
            r.startRecording()
            t.play()
            while (running) {
                val read = r.read(pcm, 0, pcm.size)
                if (read < 0) break
                val frames = read / 2
                var peak = 0f
                for (i in 0 until frames) {
                    left[i] = pcm[2 * i] / 32768f
                    right[i] = pcm[2 * i + 1] / 32768f
                    peak = max(peak, abs(left[i]) + abs(right[i]))
                }
                silentFrames = if (peak == 0f) silentFrames + frames else 0
                val status = if (silentFrames > rate * 4) "SIN SEÑAL: ¿LA APP BLOQUEA CAPTURA?" else "ACTIVO • $rate Hz"
                if (status != reported) {
                    reported = status
                    RackStore.captureStatus = status
                }
                chain.process(left, right, frames, RackStore.audioParams)
                for (i in 0 until frames) {
                    pcm[2 * i] = toShort(left[i])
                    pcm[2 * i + 1] = toShort(right[i])
                }
                t.write(pcm, 0, frames * 2)
            }
        } catch (e: Exception) {
            RackStore.captureStatus = "ERROR: ${e.javaClass.simpleName}"
        }
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { thread?.join(500) }
        runCatching { track?.stop() }
        record?.release()
        track?.release()
        record = null
        track = null
        runCatching { projection.stop() }
        Telemetry.silence()
    }
}
