package com.jesuscazares.proaudiorack.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cadena en serie, 32-bit float:
 * AI EQ → Subgraves → EQ31 → Enhancer → Crystalizer → Crossover → AGC → Limitador → salida.
 * El AGC va antes del limitador para que su BOOST nunca pase del techo.
 * Cada hilo de audio usa su propia instancia.
 */
class DspChain(val sampleRate: Int) {
    private val sr = sampleRate.toFloat()

    private val modules: Array<Pair<Int, RackModule>> = arrayOf(
        Mod.AI to AiAutoEq(sr),
        Mod.EPICENTER to SubRestorer(sr),
        Mod.EQ to GraphicEq(sr),
        Mod.BBE to SonicEnhancer(sr),
        Mod.CRYSTAL to Crystalizer(sr),
        Mod.XOVER to StereoCrossover(sr),
        Mod.AGC to MegamixAgc(sr)
    )
    private val limiter = SmartLimiter(sr)

    private var last: RackParams? = null
    private val wet = FloatArray(Mod.COUNT)
    private val fadeStep = 1f / (sr * 0.010f) // crossfade de 10 ms al encender/apagar
    private var dryL = FloatArray(BLOCK)
    private var dryR = FloatArray(BLOCK)

    private val syncL = DelayLine((sr * 0.26f).toInt())
    private val syncR = DelayLine((sr * 0.26f).toInt())

    private val fft = Fft(2048)
    private val window = FloatArray(2048) { 0.5f - 0.5f * kotlin.math.cos(2.0 * kotlin.math.PI * it / 2047).toFloat() }
    private val collect = FloatArray(2048)
    private val re = FloatArray(2048)
    private val im = FloatArray(2048)
    private var fill = 0

    private val kShelf = arrayOf(Biquad().highShelf(1500f, 4f, sr), Biquad().highShelf(1500f, 4f, sr))
    private val kHigh = arrayOf(Biquad().highPass(38f, 0.5f, sr), Biquad().highPass(38f, 0.5f, sr))
    private var loudness = 0f
    private val loudCoef = timeCoef(400f, sr)

    private val tl = FloatArray(BLOCK)
    private val tr = FloatArray(BLOCK)

    /** Procesa [n] muestras estéreo en sitio. */
    fun process(l: FloatArray, r: FloatArray, n: Int, p: RackParams) {
        if (p !== last) {
            for ((id, m) in modules) {
                m.update(p)
                if (last == null) wet[id] = if (p.on(id)) 1f else 0f
            }
            limiter.update(p)
            last = p
        }
        var offset = 0
        while (offset < n) {
            val count = min(BLOCK, n - offset)
            l.copyInto(tl, 0, offset, offset + count)
            r.copyInto(tr, 0, offset, offset + count)
            block(tl, tr, count, p)
            tl.copyInto(l, offset, 0, count)
            tr.copyInto(r, offset, 0, count)
            offset += count
        }
    }

    private fun block(l: FloatArray, r: FloatArray, n: Int, p: RackParams) {
        val trim = if (p.master) dbToLin(p.inputTrimDb) else 1f
        var inL = 0f
        var inR = 0f
        for (i in 0 until n) {
            inL = max(inL, abs(l[i]))
            inR = max(inR, abs(r[i]))
            l[i] *= trim
            r[i] *= trim
        }
        Telemetry.inL = inL
        Telemetry.inR = inR

        for ((id, module) in modules) {
            val goal = if (p.on(id)) 1f else 0f
            if (goal == 0f && wet[id] == 0f) continue
            l.copyInto(dryL, 0, 0, n)
            r.copyInto(dryR, 0, 0, n)
            module.process(l, r, n)
            if (goal != 1f || wet[id] != 1f) {
                var w = wet[id]
                for (i in 0 until n) {
                    w = if (goal > w) min(goal, w + fadeStep) else max(goal, w - fadeStep)
                    l[i] = dryL[i] + (l[i] - dryL[i]) * w
                    r[i] = dryR[i] + (r[i] - dryR[i]) * w
                }
                wet[id] = w
            }
        }

        val outGainL = dbToLin(p.outLeftDb)
        val outGainR = dbToLin(p.outRightDb)
        for (i in 0 until n) {
            l[i] *= outGainL
            r[i] *= outGainR
        }
        limiter.process(l, r, n)

        var outL = 0f
        var outR = 0f
        val delay = (p.lipSyncMs * 0.001f * sr).toInt()
        for (i in 0 until n) {
            val a = kHigh[0].process(kShelf[0].process(l[i]))
            val b = kHigh[1].process(kShelf[1].process(r[i]))
            val sq = a * a + b * b
            loudness = sq + loudCoef * (loudness - sq)
            collect[fill++] = (l[i] + r[i]) * 0.5f
            if (fill == 2048) {
                analyze()
                fill = 0
            }
            l[i] = syncL.process(l[i], delay)
            r[i] = syncR.process(r[i], delay)
            outL = max(outL, abs(l[i]))
            outR = max(outR, abs(r[i]))
        }
        Telemetry.outL = outL
        Telemetry.outR = outR
        Telemetry.lufs = -0.691f + 10f * kotlin.math.log10(max(loudness, 1e-7f))
        Telemetry.sampleRate = sampleRate
    }

    private fun analyze() {
        for (i in 0 until 2048) {
            re[i] = collect[i] * window[i]
            im[i] = 0f
        }
        fft.transform(re, im)
        val hz = sr / 2048f
        for (b in 0 until 31) {
            val from = max(1, (ISO_BANDS[b] / 1.122f / hz).toInt())
            val to = min(1023, max(from, (ISO_BANDS[b] * 1.122f / hz).toInt()))
            var peak = 0f
            for (k in from..to) peak = max(peak, re[k] * re[k] + im[k] * im[k])
            Telemetry.spectrum[b] = 10f * kotlin.math.log10(max(peak / (512f * 512f), 1e-9f))
        }
    }

    companion object {
        const val BLOCK = 512
    }
}
