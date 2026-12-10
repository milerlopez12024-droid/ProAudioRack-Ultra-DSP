package com.jesuscazares.proaudiorack.audio

import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.jesuscazares.proaudiorack.dsp.Telemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Track(val uri: Uri, val title: String, val durationMs: Long, val sampleRate: Int)

/** Reproductor local. Todas las funciones de control se llaman desde el hilo principal. */
object PlayerHub {
    var tracks by mutableStateOf(listOf<Track>())
        private set
    var index by mutableStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set

    private var player: ExoPlayer? = null

    private fun obtain(context: Context): ExoPlayer {
        player?.let { return it }
        val app = context.applicationContext
        val factory = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(context)
                // Salida física PCM16: evita ERROR_CODE_AUDIO_TRACK_INIT_FAILED.
                .setEnableFloatOutput(false)
                .setAudioProcessors(arrayOf(RackAudioProcessor()))
                .build()
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val created = ExoPlayer.Builder(app, factory)
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        created.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (!isPlaying && !RackStore.capturing) Telemetry.silence()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                index = created.currentMediaItemIndex
            }

            override fun onPlayerError(e: PlaybackException) {
                error = e.errorCodeName
            }
        })
        player = created
        return created
    }

    suspend fun add(context: Context, uris: List<Uri>) {
        val app = context.applicationContext
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                runCatching {
                    runCatching {
                        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    read(app, uri)
                }.getOrNull()
            }
        }
        val p = obtain(app)
        val fresh = loaded.filter { n -> tracks.none { it.uri == n.uri } }
        tracks = tracks + fresh
        p.addMediaItems(fresh.map { MediaItem.fromUri(it.uri) })
        p.prepare()
        loading = false
        persist(app)
    }

    suspend fun restore(context: Context) {
        if (tracks.isNotEmpty()) return
        val saved = context.getSharedPreferences("playlist", Context.MODE_PRIVATE).getString("uris", "") ?: ""
        if (saved.isNotEmpty()) add(context, saved.split("\n").map { Uri.parse(it) })
    }

    private fun persist(context: Context) {
        context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
            .edit().putString("uris", tracks.joinToString("\n") { it.uri.toString() }).apply()
    }

    private fun read(context: Context, uri: Uri): Track {
        var title = "Pista"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) title = it.getString(0) ?: title
        }
        var duration = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { if (it.isNotBlank()) title = it }
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
        var rate = 0
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    break
                }
            }
        } finally {
            extractor.release()
        }
        return Track(uri, title, duration, rate)
    }

    fun play(context: Context) {
        if (tracks.isEmpty()) return
        error = ""
        val p = obtain(context)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0, 0L)
        RackAudioService.keepAlive(context)
        p.play()
    }

    fun playAt(context: Context, i: Int) {
        val p = obtain(context)
        if (i !in tracks.indices) return
        p.seekTo(i, 0L)
        index = i
        play(context)
    }

    fun pause() {
        player?.pause()
    }

    fun stop(context: Context) {
        player?.pause()
        player?.seekTo(0L)
        if (!RackStore.capturing) RackAudioService.stopAll(context)
    }

    fun next() {
        player?.seekToNextMediaItem()
    }

    fun previous() {
        player?.seekToPreviousMediaItem()
    }

    fun remove(context: Context, i: Int) {
        if (i !in tracks.indices) return
        player?.removeMediaItem(i)
        tracks = tracks.filterIndexed { k, _ -> k != i }
        index = player?.currentMediaItemIndex ?: 0
        persist(context)
    }

    fun position(): Long = player?.currentPosition ?: 0L

    fun seek(fraction: Float) {
        val duration = tracks.getOrNull(index)?.durationMs ?: return
        player?.seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }
}
