package com.jesuscazares.proaudiorack.audio

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.jesuscazares.proaudiorack.MainActivity
import com.jesuscazares.proaudiorack.R

class RackAudioService : Service() {
    private var capture: CaptureEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CAPTURE -> startCapture(intent)
            ACTION_STOP_CAPTURE -> {
                stopCapture()
                if (PlayerHub.playing) foreground(false) else shutdown()
            }
            ACTION_STOP -> {
                PlayerHub.pause()
                stopCapture()
                shutdown()
            }
            else -> foreground(capture != null)
        }
        return START_NOT_STICKY
    }

    private fun foreground(projection: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Motor de audio", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RackAudioService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_knob)
            .setContentTitle("ProAudioRack Studio")
            .setContentText(if (projection) "Procesando audio global" else "Reproduciendo con DSP")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "DETENER", stop).build())
            .setOngoing(true)
            .build()

        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (projection) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 30 && mic == PackageManager.PERMISSION_GRANTED) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
        }
        startForeground(1, notification, type)

        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ProAudioRack:dsp")
                .apply { acquire() }
        }
    }

    private fun startCapture(intent: Intent) {
        // El servicio debe estar en primer plano ANTES de pedir el MediaProjection.
        foreground(true)
        stopCapture()
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
        val projection: MediaProjection? = runCatching {
            data?.let { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, it) }
        }.getOrNull()
        if (projection == null) {
            RackStore.captureStatus = "PERMISO DENEGADO"
            shutdown()
            return
        }
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (RackStore.capturing) {
                    stopCapture()
                    if (!PlayerHub.playing) shutdown()
                }
            }
        }, Handler(Looper.getMainLooper()))
        val engine = CaptureEngine(projection, RackStore.alarmOutput)
        if (engine.start()) {
            capture = engine
            RackStore.capturing = true
        } else {
            engine.stop()
            RackStore.captureStatus = "NO SE PUDO ABRIR EL AUDIO"
            shutdown()
        }
    }

    private fun stopCapture() {
        val engine = capture ?: return
        capture = null
        RackStore.capturing = false
        RackStore.captureStatus = "EN ESPERA"
        engine.stop()
    }

    private fun shutdown() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopCapture()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "rack_audio"
        private const val ACTION_CAPTURE = "rack.CAPTURE"
        private const val ACTION_STOP_CAPTURE = "rack.STOP_CAPTURE"
        private const val ACTION_STOP = "rack.STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        private fun intent(context: Context) = Intent(context, RackAudioService::class.java)

        fun keepAlive(context: Context) {
            ContextCompat.startForegroundService(context, intent(context))
        }

        fun startCapture(context: Context, code: Int, data: Intent) {
            ContextCompat.startForegroundService(
                context,
                intent(context).setAction(ACTION_CAPTURE).putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            )
        }

        fun stopCapture(context: Context) {
            context.startService(intent(context).setAction(ACTION_STOP_CAPTURE))
        }

        fun stopAll(context: Context) {
            context.stopService(intent(context))
        }
    }
}
