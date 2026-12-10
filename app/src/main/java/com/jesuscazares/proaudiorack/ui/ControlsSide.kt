package com.jesuscazares.proaudiorack.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jesuscazares.proaudiorack.audio.OfflineConverter
import com.jesuscazares.proaudiorack.audio.OutputRoute
import com.jesuscazares.proaudiorack.audio.PlayerHub
import com.jesuscazares.proaudiorack.audio.RackAudioService
import com.jesuscazares.proaudiorack.audio.RackStore
import com.jesuscazares.proaudiorack.audio.ShizukuHelper
import com.jesuscazares.proaudiorack.audio.detectRoute
import com.jesuscazares.proaudiorack.dsp.Telemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun clock(ms: Long): String = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

// ───────── Reproductor ─────────
@Composable
fun PlayerUnit() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val skin = LocalSkin.current
    val track = PlayerHub.tracks.getOrNull(PlayerHub.index)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { PlayerHub.add(context, uris) }
    }
    RackUnit(
        "RACK RECORDER • REPRODUCTOR",
        "ARCHIVOS LOCALES CON TODA LA CADENA DSP",
        PlayerHub.playing,
        { HwButton("+ CARGAR", PlayerHub.loading) { picker.launch(arrayOf("audio/*")) } }
    ) {
        Column(
            Modifier.fillMaxWidth().background(skin.screen).padding(10.dp)
        ) {
            Label(track?.title ?: "NO DISC • CARGA TUS CANCIONES", color = skin.glow, size = 14.sp, mono = true, glow = true)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Readout(Modifier.weight(1f), size = 20.sp) {
                    "${clock(PlayerHub.position())} / ${clock(track?.durationMs ?: 0L)}"
                }
                val rate = track?.sampleRate ?: 0
                Label(if (rate > 0) "%.1f kHz".format(rate / 1000f) else "--.- kHz", color = skin.glow, size = 12.sp, mono = true)
            }
            if (PlayerHub.error.isNotEmpty()) Label(PlayerHub.error, color = Color(0xFFFFE02E), size = 10.sp, mono = true)
        }
        Screen(
            26.dp,
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .pointerInput(Unit) { detectTapGestures { PlayerHub.seek(it.x / size.width) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ -> PlayerHub.seek(change.position.x / size.width) }
                }
        ) {
            val duration = PlayerHub.tracks.getOrNull(PlayerHub.index)?.durationMs ?: 0L
            val f = if (duration > 0) (PlayerHub.position().toFloat() / duration).coerceIn(0f, 1f) else 0f
            drawRoundRect(skin.glow.copy(alpha = 0.2f), Offset(0f, size.height * 0.3f), Size(size.width, size.height * 0.4f), CornerRadius(8f))
            drawRoundRect(skin.glow, Offset(0f, size.height * 0.3f), Size(size.width * f, size.height * 0.4f), CornerRadius(8f))
            drawCircle(Color.White, size.height * 0.45f, Offset(size.width * f, size.height / 2))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            HwButton("PREV", false, Modifier.weight(1f)) { PlayerHub.previous() }
            Gap(4.dp)
            HwButton("PLAY", PlayerHub.playing, Modifier.weight(1f)) { PlayerHub.play(context) }
            Gap(4.dp)
            HwButton("PAUSE", false, Modifier.weight(1f)) { PlayerHub.pause() }
            Gap(4.dp)
            HwButton("STOP", false, Modifier.weight(1f)) { PlayerHub.stop(context) }
            Gap(4.dp)
            HwButton("NEXT", false, Modifier.weight(1f)) { PlayerHub.next() }
        }
    }
}

@Composable
fun PlaylistUnit() {
    val context = LocalContext.current
    val skin = LocalSkin.current
    RackUnit("LISTA DE REPRODUCCIÓN", "${PlayerHub.tracks.size} PISTAS • TOCA PARA REPRODUCIR", PlayerHub.tracks.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().background(skin.screen).padding(6.dp)) {
            if (PlayerHub.tracks.isEmpty()) Label("(VACÍA)", color = skin.dim, mono = true)
            PlayerHub.tracks.forEachIndexed { i, t ->
                Row(
                    Modifier.fillMaxWidth().height(32.dp).clickable { PlayerHub.playAt(context, i) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val color = if (i == PlayerHub.index) skin.glow else skin.dim
                    Label("%02d  %s".format(i + 1, t.title), Modifier.weight(1f), color = color, size = 11.sp, mono = true)
                    Label(clock(t.durationMs), color = color, mono = true)
                    Label("✕", Modifier.clickable { PlayerHub.remove(context, i) }.padding(start = 12.dp, end = 4.dp), color = skin.dim, size = 13.sp)
                }
            }
        }
    }
}

// ───────── Captura global ─────────
@Composable
fun CaptureUnit() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shizuku by remember { mutableStateOf("OPCIONAL: EVITA EL DIÁLOGO DE CAPTURA") }
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            PlayerHub.pause()
            RackAudioService.startCapture(context, result.resultCode, data)
        } else {
            RackStore.captureStatus = "PERMISO CANCELADO"
        }
    }
    fun ask() {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection.launch(manager.createScreenCaptureIntent())
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ask()
        else RackStore.captureStatus = "FALTA PERMISO DE AUDIO"
    }
    RackUnit("SONIDO GLOBAL / YOUTUBE DSP", "CAPTURA DE OTRAS APPS", RackStore.capturing) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Rocker("DSP", RackStore.capturing) {
                if (RackStore.capturing) {
                    RackAudioService.stopCapture(context)
                } else {
                    val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
                    permissions.launch(wanted.toTypedArray())
                }
            }
            Gap(10.dp)
            Label(RackStore.captureStatus, Modifier.weight(1f), color = LocalSkin.current.ink, size = 12.sp, mono = true)
        }
        Label("La app original sigue sonando. Para no oír doble:", Modifier.padding(top = 6.dp), size = 10.sp, bold = false)
        Label("activa SALIDA ALARMA y baja el volumen multimedia.", size = 10.sp, bold = false)
        HwButton(
            if (RackStore.alarmOutput) "SALIDA ALARMA: SÍ" else "SALIDA ALARMA: NO",
            RackStore.alarmOutput,
            Modifier.fillMaxWidth().padding(top = 6.dp)
        ) {
            RackStore.alarmOutput = !RackStore.alarmOutput
            if (RackStore.capturing) {
                RackAudioService.stopCapture(context)
                RackStore.captureStatus = "VUELVE A ENCENDER"
            }
        }
        HwButton("SHIZUKU: CONCEDER CAPTURA", false, Modifier.fillMaxWidth().padding(top = 4.dp)) {
            scope.launch {
                shizuku = withContext(Dispatchers.IO) { ShizukuHelper.grantProjection(context) }
            }
        }
        Label(shizuku, Modifier.padding(top = 4.dp), color = LocalSkin.current.dim, size = 9.sp)
    }
}

// ───────── TV / Lip-sync ─────────
@Composable
fun TvUnit() {
    val context = LocalContext.current
    val p = RackStore.params
    var route by remember { mutableStateOf(detectRoute(context)) }
    DisposableEffect(Unit) {
        val manager = context.getSystemService(AudioManager::class.java)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                route = detectRoute(context)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                route = detectRoute(context)
            }
        }
        manager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { manager.unregisterAudioDeviceCallback(callback) }
    }
    RackUnit("TV LG / THINQ LIVE DSP", "DETECTOR DE SALIDA • SINCRONÍA DE LABIOS", route.first == OutputRoute.TV) {
        for (option in OutputRoute.values()) {
            Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Led(if (route.first == option) CRIMSON.accent else Color(0xFF2A0A0D), 9.dp)
                Gap(8.dp)
                val extra = if (route.first == option && route.second.isNotEmpty()) " • ${route.second}" else ""
                Label(option.label + extra, Modifier.weight(1f), size = 11.sp)
            }
        }
        KnobRow {
            Knob("LIP-SYNC", p.lipSyncMs, 0f, 250f, 0f, "${p.lipSyncMs.roundToInt()} ms", diameter = 70.dp) { v ->
                RackStore.update { it.copy(lipSyncMs = v) }
            }
        }
    }
}

// ───────── Convertidor ─────────
@Composable
fun ConverterUnit() {
    val context = LocalContext.current
    val track = PlayerHub.tracks.getOrNull(PlayerHub.index)
    RackUnit("RECORDER OFFLINE", "EXPORTA A Music/ProAudioRack_Processed/", OfflineConverter.busy) {
        Label("PISTA: ${track?.title ?: "—"}", size = 11.sp, mono = true)
        Screen(24.dp, Modifier.fillMaxWidth().padding(top = 6.dp)) {
            ledBar(OfflineConverter.progress, 0f, size.height, 32)
        }
        Label(OfflineConverter.message, Modifier.padding(top = 4.dp), size = 10.sp, mono = true)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            HwButton("● GRABAR WAV", OfflineConverter.busy, Modifier.weight(1f)) {
                if (track != null) OfflineConverter.start(context, track, false)
            }
            Gap(4.dp)
            HwButton("● GRABAR M4A (AAC)", OfflineConverter.busy, Modifier.weight(1f)) {
                if (track != null) OfflineConverter.start(context, track, true)
            }
        }
    }
}

// ───────── Amplificador maestro ─────────
@Composable
fun AmpUnit() {
    val p = RackStore.params
    RackUnit("STUDIO POWER AMP", "NIVEL DE SALIDA ESTÉREO", p.master) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Knob("CH A", p.outLeftDb, -24f, 6f, 0f, "%+.1f dB".format(p.outLeftDb), diameter = 90.dp) { v ->
                RackStore.update { it.copy(outLeftDb = v) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Screen(44.dp, Modifier.fillMaxWidth()) {
                    ledBar(meterPosition(Telemetry.outL), 0f, size.height * 0.4f, 14)
                    ledBar(meterPosition(Telemetry.outR), size.height * 0.6f, size.height * 0.4f, 14)
                }
                Readout(Modifier.fillMaxWidth(), align = TextAlign.Center) {
                    if (Telemetry.limiterGrDb > 3f) "CLIP GUARD" else "IDLE / OK"
                }
            }
            Knob("CH B", p.outRightDb, -24f, 6f, 0f, "%+.1f dB".format(p.outRightDb), diameter = 90.dp) { v ->
                RackStore.update { it.copy(outRightDb = v) }
            }
        }
    }
}

// ───────── Reposo visual ─────────
@Composable
fun EcoUnit() {
    RackUnit("ECO • REPOSO VISUAL", "PAUSA ANIMACIONES • EL AUDIO SIGUE", !RackStore.eco) {
        Screen(46.dp, Modifier.fillMaxWidth()) {
            var x = 0f
            while (x < size.width) {
                drawRoundRect(Color(0xFF000000), Offset(x, 0f), Size(7f, size.height), CornerRadius(4f))
                drawRoundRect(Color(0x33FFFFFF), Offset(x + 7f, 0f), Size(1f, size.height))
                x += 16f
            }
        }
        HwButton(
            if (RackStore.eco) "REANUDAR ANIMACIONES" else "MODO REPOSO VISUAL",
            RackStore.eco,
            Modifier.fillMaxWidth().padding(top = 6.dp)
        ) { RackStore.eco = !RackStore.eco }
    }
}
