package com.jesuscazares.proaudiorack.audio

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jesuscazares.proaudiorack.dsp.DspChain
import com.jesuscazares.proaudiorack.dsp.RackParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Procesa una pista completa por la cadena DSP y la guarda en Music/ProAudioRack_Processed/. */
object OfflineConverter {
    var busy by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set
    var message by mutableStateOf("LISTO")
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private interface Sink {
        fun write(pcm: ShortArray, count: Int)
        fun finish()
        fun abort()
    }

    fun start(context: Context, track: Track, aac: Boolean) {
        if (busy) return
        busy = true
        progress = 0f
        message = "PROCESANDO…"
        val app = context.applicationContext
        val params = RackStore.audioParams.copy(lipSyncMs = 0f)
        scope.launch {
            val temp = File(app.cacheDir, "render.tmp")
            try {
                render(app, track, params, temp, aac)
                val base = track.title.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _.-]"), "").take(60)
                val name = "${base.ifBlank { "pista" }}_RACK.${if (aac) "m4a" else "wav"}"
                publish(app, temp, name, if (aac) "audio/mp4" else "audio/x-wav")
                message = "GUARDADO: $name"
            } catch (e: Exception) {
                message = "ERROR: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                temp.delete()
                busy = false
            }
        }
    }

    private fun render(context: Context, track: Track, params: RackParams, temp: File, aac: Boolean) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var sink: Sink? = null
        var done = false
        try {
            extractor.setDataSource(context, track.uri, null)
            val trackIndex = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            var chain: DspChain? = null
            var left = FloatArray(0)
            var right = FloatArray(0)
            var out = ShortArray(0)
            val info = MediaCodec.BufferInfo()
            var inputDone = false

            fun emit(frames: Int) {
                chain!!.process(left, right, frames, params)
                for (i in 0 until frames) {
                    out[2 * i] = toShort(left[i])
                    out[2 * i + 1] = toShort(right[i])
                }
                sink!!.write(out, frames * 2)
            }

            fun ensure(frames: Int) {
                if (left.size < frames) {
                    left = FloatArray(frames)
                    right = FloatArray(frames)
                    out = ShortArray(frames * 2)
                }
                if (chain == null) {
                    chain = DspChain(rate)
                    sink = if (aac) AacSink(temp, rate) else WavSink(temp, rate)
                }
            }

            while (!done) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buffer = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val frames = info.size / ((if (floatPcm) 4 else 2) * channels)
                    if (frames > 0) {
                        ensure(frames)
                        for (n in 0 until frames) {
                            for (c in 0 until channels) {
                                val v = if (floatPcm) buffer.float else buffer.short / 32768f
                                if (c == 0) {
                                    left[n] = v
                                    right[n] = v
                                } else if (c == 1) {
                                    right[n] = v
                                }
                            }
                        }
                        emit(frames)
                        if (track.durationMs > 0) {
                            progress = min(0.99f, info.presentationTimeUs / 1000f / track.durationMs)
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                }
            }
            check(chain != null) { "No se pudo decodificar la pista" }
            // Cola para vaciar retardos y ambiente.
            val tail = rate / 2
            ensure(tail)
            left.fill(0f)
            right.fill(0f)
            emit(tail)
            sink!!.finish()
            sink = null
            progress = 1f
        } finally {
            sink?.abort()
            runCatching { decoder?.stop() }
            decoder?.release()
            extractor.release()
        }
    }

    private class WavSink(file: File, private val rate: Int) : Sink {
        private val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
        private var bytes = 0L
        private var buffer = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)

        override fun write(pcm: ShortArray, count: Int) {
            if (buffer.capacity() < count * 2) buffer = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
            buffer.clear()
            for (i in 0 until count) buffer.putShort(pcm[i])
            raf.write(buffer.array(), 0, count * 2)
            bytes += count * 2
        }

        override fun finish() {
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            h.putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            h.put("data".toByteArray()).putInt(bytes.toInt())
            raf.seek(0)
            raf.write(h.array())
            raf.close()
        }

        override fun abort() {
            raf.close()
        }
    }

    private class AacSink(file: File, private val rate: Int) : Sink {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val info = MediaCodec.BufferInfo()
        private var trackIndex = -1
        private var frames = 0L

        init {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        override fun write(pcm: ShortArray, count: Int) {
            var offset = 0
            while (offset < count) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buffer = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                    buffer.clear()
                    val n = min(count - offset, buffer.remaining() / 4 * 2)
                    for (k in 0 until n) buffer.putShort(pcm[offset + k])
                    codec.queueInputBuffer(i, 0, n * 2, frames * 1_000_000L / rate, 0)
                    frames += n / 2
                    offset += n
                }
                drain(false)
            }
        }

        private fun drain(end: Boolean) {
            while (true) {
                val o = codec.dequeueOutputBuffer(info, if (end) 10_000L else 0L)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (o >= 0) {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0) muxer.writeSampleData(trackIndex, codec.getOutputBuffer(o)!!, info)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (!end) {
                    return
                }
            }
        }

        override fun finish() {
            var queued = false
            while (!queued) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    codec.queueInputBuffer(i, 0, 0, frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queued = true
                } else {
                    drain(false)
                }
            }
            drain(true)
            codec.stop()
            codec.release()
            muxer.stop()
            muxer.release()
        }

        override fun abort() {
            runCatching { codec.release() }
            runCatching { muxer.release() }
        }
    }

    private fun publish(context: Context, source: File, name: String, mime: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/ProAudioRack_Processed/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("No se pudo crear el archivo")
        try {
            resolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
