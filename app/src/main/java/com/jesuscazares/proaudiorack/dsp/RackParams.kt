package com.jesuscazares.proaudiorack.dsp

/** Índices de módulo: coinciden con los interruptores 1-9 del módulo de energía. */
object Mod {
    const val AI = 0
    const val EPICENTER = 1
    const val EQ = 2
    const val BBE = 3
    const val CRYSTAL = 4
    const val XOVER = 5
    const val LIMITER = 6
    const val AGC = 7
    const val COUNT = 8
}

/** Foto inmutable de todos los controles. La interfaz crea copias; el hilo de audio solo lee. */
data class RackParams(
    val master: Boolean = true,
    val power: List<Boolean> = listOf(true, true, true, true, true, false, true, false),
    val inputTrimDb: Float = -4f,

    val aiSens: Float = 0.4f,

    val epWide: Float = 0.5f,
    val epSweepHz: Float = 40f,
    val epEffect: Float = 0.4f,
    val epSub: Float = 0.5f,

    val eqGains: List<Float> = List(31) { 0f },
    val eqIn: Boolean = true,
    val eqRange12: Boolean = true,
    val fbq: Boolean = false,
    val eqComp: Boolean = false,
    val eqLimiter: Boolean = false,

    val bbeContourA: Float = 0.35f,
    val bbeProcessA: Float = 0.35f,
    val bbeContourB: Float = 0.35f,
    val bbeProcessB: Float = 0.35f,
    val bbeLink: Boolean = true,

    val cryClarity: Float = 0.35f,
    val cryAir: Float = 0.3f,
    val cryPresence: Float = 0.25f,
    val ambMix: Float = 0f,
    val ambTimeMs: Float = 90f,

    val xGainDb: Float = 0f,
    val xLowHz: Float = 120f,
    val xHighHz: Float = 3200f,
    val xLowDb: Float = 0f,
    val xMidDb: Float = 0f,
    val xHighDb: Float = 0f,
    val xThreeWay: Boolean = false,
    val xSolo: Int = 0, // 0 = todas, 1 = LOW/SUB, 2 = MID, 3 = HIGH

    val limThresholdDb: Float = -3f,
    val limReleaseMs: Float = 180f,
    val limRatio: Float = 20f,

    val agcTargetDb: Float = -16f,
    val agcSpeed: Float = 0.3f,
    val agcMaxBoostDb: Float = 6f,

    val outLeftDb: Float = 0f,
    val outRightDb: Float = 0f,
    val lipSyncMs: Float = 0f
) {
    fun on(module: Int): Boolean = master && power[module]
}
