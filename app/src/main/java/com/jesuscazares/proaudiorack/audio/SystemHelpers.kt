package com.jesuscazares.proaudiorack.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import rikka.shizuku.Shizuku

enum class OutputRoute(val label: String) {
    SPEAKER("Altavoz Interno"),
    HEADPHONES("Audífonos / Bluetooth A2DP"),
    TV("TV LG ThinQ / HDMI")
}

/** Detecta la salida por los dispositivos conectados (el nombre identifica al televisor). */
fun detectRoute(context: Context): Pair<OutputRoute, String> {
    val manager = context.getSystemService(AudioManager::class.java)
    val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val hdmi = devices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC
    }
    if (hdmi != null) return OutputRoute.TV to hdmi.productName.toString()
    val external = devices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    } ?: return OutputRoute.SPEAKER to ""
    val name = external.productName.toString()
    val isTv = Regex("(\\bLG\\b|webOS|ThinQ|\\bTV\\b)", RegexOption.IGNORE_CASE).containsMatchIn(name)
    return (if (isTv) OutputRoute.TV else OutputRoute.HEADPHONES) to name
}

/** Opcional: con Shizuku se concede PROJECT_MEDIA para no ver el diálogo de captura cada vez. */
object ShizukuHelper {
    fun grantProjection(context: Context): String = try {
        if (!Shizuku.pingBinder()) {
            "SHIZUKU NO ESTÁ ACTIVO"
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(77)
            "ACEPTA EL PERMISO Y VUELVE A TOCAR"
        } else {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            method.isAccessible = true
            val command = arrayOf("appops", "set", context.packageName, "PROJECT_MEDIA", "allow")
            val process = method.invoke(null, command, null, null) as java.lang.Process
            if (process.waitFor() == 0) "PERMISO DE CAPTURA CONCEDIDO" else "SHIZUKU RECHAZÓ EL COMANDO"
        }
    } catch (e: Throwable) {
        "SHIZUKU NO DISPONIBLE"
    }
}
