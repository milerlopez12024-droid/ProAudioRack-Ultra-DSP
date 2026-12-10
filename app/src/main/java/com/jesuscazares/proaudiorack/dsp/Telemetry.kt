package com.jesuscazares.proaudiorack.dsp

/**
 * Lecturas para la interfaz. El audio escribe y la UI solo lee cuando dibuja,
 * así los medidores no provocan recomposición de la lista.
 */
object Telemetry {
    const val SCOPE = 160

    @Volatile var inL = 0f
    @Volatile var inR = 0f
    @Volatile var outL = 0f
    @Volatile var outR = 0f
    val spectrum = FloatArray(31) { -90f }
    val aiGains = FloatArray(4)
    val notchHz = FloatArray(6)
    @Volatile var epicenter = 0f
    @Volatile var bbe = 0f
    @Volatile var crystal = 0f
    @Volatile var limiterGrDb = 0f
    @Volatile var lufs = -70f
    @Volatile var agcDb = 0f
    @Volatile var sampleRate = 48000
    val scopeEnv = FloatArray(SCOPE)
    val scopeGr = FloatArray(SCOPE)
    @Volatile var scopePos = 0

    fun silence() {
        inL = 0f; inR = 0f; outL = 0f; outR = 0f
        epicenter = 0f; bbe = 0f; crystal = 0f; limiterGrDb = 0f; lufs = -70f
        spectrum.fill(-90f)
        scopeEnv.fill(0f)
        scopeGr.fill(0f)
    }
}
