package com.jesuscazares.proaudiorack.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Un módulo del rack. Procesa estéreo en sitio sin reservar memoria. */
abstract class RackModule {
    /** Recalcula coeficientes cuando cambian los controles. */
    abstract fun update(p: RackParams)
    abstract fun process(l: FloatArray, r: FloatArray, n: Int)
}

// ───────────────────────── 1. AI AUTO-EQ ─────────────────────────
class AiAutoEq(private val sr: Float) : RackModule() {
    private val probes = arrayOf(
        Biquad().lowPass(70f, 0.7f, sr),
        Biquad().bandPass(250f, 0.9f, sr),
        Biquad().bandPass(3000f, 0.9f, sr),
        Biquad().highPass(9000f, 0.7f, sr),
        Biquad().bandPass(900f, 0.7f, sr) // referencia de medios
    )
    private val energy = DoubleArray(5)
    private var count = 0
    // Nivel esperado de cada banda respecto a los medios (dB).
    private val target = floatArrayOf(2f, 1f, -6f, -14f)
    private val maxBoost = floatArrayOf(7f, 4f, 5f, 7f)
    private val goal = FloatArray(4)
    private val gain = FloatArray(4)
    private val sub = stereoBiquad()
    private val warm = stereoBiquad()
    private val clar = stereoBiquad()
    private val air = stereoBiquad()
    private val excHp = stereoBiquad()
    private val excPost = stereoBiquad()
    private var sens = 0.4f
    private var exciter = 0f

    init {
        for (c in 0..1) {
            excHp[c].highPass(4500f, 0.7f, sr)
            excPost[c].highPass(9000f, 0.7f, sr)
        }
        apply()
    }

    override fun update(p: RackParams) { sens = p.aiSens }

    private fun apply() {
        for (c in 0..1) {
            sub[c].lowShelf(60f, gain[0], sr)
            warm[c].peaking(250f, 0.9f, gain[1], sr)
            clar[c].peaking(3000f, 0.9f, gain[2], sr)
            air[c].highShelf(10000f, gain[3], sr)
        }
        exciter = gain[3] / maxBoost[3] * 0.35f
    }

    private fun analyze() {
        val ref = 10f * kotlin.math.log10(max(energy[4] / count, 1e-12).toFloat())
        // Con señal muy baja se congela la curva para no levantar ruido.
        if (ref > -55f) {
            for (i in 0..3) {
                val level = 10f * kotlin.math.log10(max(energy[i] / count, 1e-12).toFloat())
                goal[i] = ((target[i] - (level - ref)) * 0.6f).coerceIn(0f, maxBoost[i])
            }
        }
        for (i in 0..3) {
            // Motor lento (≈2 s): corrige el balance sin bombear con el bombo.
            gain[i] += (goal[i] * sens - gain[i]) * 0.05f
            Telemetry.aiGains[i] = gain[i]
        }
        energy.fill(0.0)
        count = 0
        apply()
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        val window = (sr * 0.1f).toInt()
        for (i in 0 until n) {
            val m = (l[i] + r[i]) * 0.5f
            for (b in 0..4) {
                val v = probes[b].process(m)
                energy[b] += (v * v).toDouble()
            }
            if (++count >= window) analyze()
            l[i] = channel(l[i], 0)
            r[i] = channel(r[i], 1)
        }
    }

    private fun channel(x: Float, c: Int): Float {
        val h = excHp[c].process(x)
        val harm = excPost[c].process(h * abs(h) * 2f + abs(h) * 0.5f)
        return air[c].process(clar[c].process(warm[c].process(sub[c].process(x)))) + harm * exciter
    }
}

// ───────────────────────── 2. RESTAURADOR DE SUBGRAVES ─────────────────────────
/** Reconstruye la octava inferior a partir de los armónicos de bajo (divisor de frecuencia). */
class SubRestorer(private val sr: Float) : RackModule() {
    private val detect1 = Biquad()
    private val detect2 = Biquad()
    private val smooth1 = Biquad()
    private val smooth2 = Biquad()
    private val rumble = Biquad()
    private val env = Envelope().apply { set(4f, 90f, sr) }
    private var flip = 1f
    private var armed = false
    private var amount = 0f

    override fun update(p: RackParams) {
        val center = p.epSweepHz * 2f
        val q = 2.2f - 1.8f * p.epWide
        detect1.bandPass(center, q, sr)
        detect2.bandPass(center, q, sr)
        smooth1.lowPass(p.epSweepHz * 1.7f, 0.8f, sr)
        smooth2.lowPass(p.epSweepHz * 1.7f, 0.6f, sr)
        rumble.highPass(22f, 0.7f, sr)
        amount = p.epEffect * (0.5f + p.epSub * 2.5f)
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        var peak = 0f
        for (i in 0 until n) {
            val d = detect2.process(detect1.process((l[i] + r[i]) * 0.5f))
            val e = env.process(d)
            val threshold = e * 0.2f
            if (d < -threshold) armed = true
            if (armed && d > threshold && e > 0.002f) {
                flip = -flip
                armed = false
            }
            val s = rumble.process(smooth2.process(smooth1.process(abs(d) * flip))) * amount
            peak = max(peak, abs(s))
            l[i] += s
            r[i] += s
        }
        Telemetry.epicenter = peak
    }
}

// ───────────────────── 3. EQ 31 BANDAS + FBQ ─────────────────────
class GraphicEq(private val sr: Float) : RackModule() {
    private val bands = Array(31) { stereoBiquad() }
    private val active = BooleanArray(31)
    private var eqIn = true
    private var fbq = false
    private var comp = false
    private var limit = false

    private val fft = Fft(4096)
    private val window = FloatArray(4096) { 0.5f - 0.5f * kotlin.math.cos(2.0 * kotlin.math.PI * it / 4095).toFloat() }
    private val re = FloatArray(4096)
    private val im = FloatArray(4096)
    private val mag = FloatArray(2048)
    private val collect = FloatArray(4096)
    private var fill = 0
    private var candidate = 0
    private var persistence = 0
    private val notches = Array(6) { stereoBiquad() }
    private val notchHz = FloatArray(6)
    private var nextNotch = 0
    private val compEnv = Envelope().apply { set(15f, 250f, sr) }
    private val limEnv = Envelope().apply { set(0.2f, 120f, sr) }

    override fun update(p: RackParams) {
        val range = if (p.eqRange12) 12f else 6f
        for (b in 0 until 31) {
            val g = p.eqGains[b].coerceIn(-range, range)
            val on = abs(g) > 0.05f && ISO_BANDS[b] < sr * 0.45f
            if (on) for (c in 0..1) bands[b][c].peaking(ISO_BANDS[b], 4.32f, g, sr)
            if (!on && active[b]) for (c in 0..1) bands[b][c].reset()
            active[b] = on
        }
        eqIn = p.eqIn
        if (fbq && !p.fbq) clearNotches()
        fbq = p.fbq
        comp = p.eqComp
        limit = p.eqLimiter
    }

    private fun clearNotches() {
        notchHz.fill(0f)
        Telemetry.notchHz.fill(0f)
        persistence = 0
        for (nf in notches) for (c in 0..1) nf[c].reset()
    }

    /** Busca un tono estrecho y sostenido (acople) y coloca un notch. */
    private fun hunt() {
        for (i in 0 until 4096) {
            re[i] = collect[i] * window[i]
            im[i] = 0f
        }
        fft.transform(re, im)
        var best = 0
        var bestValue = 0f
        var total = 0f
        for (k in 8 until 1500) {
            mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            total += mag[k]
            if (mag[k] > bestValue) {
                bestValue = mag[k]
                best = k
            }
        }
        val average = total / 1492f
        val isTone = bestValue > 40f && bestValue > average * 40f
        if (isTone && abs(best - candidate) <= 1) persistence++ else persistence = 0
        candidate = best
        if (persistence >= 14) { // ≈1.2 s sostenido
            val hz = best * sr / 4096f
            if (notchHz.none { it > 0f && abs(it - hz) < hz * 0.03f }) {
                notchHz[nextNotch] = hz
                Telemetry.notchHz[nextNotch] = hz
                for (c in 0..1) notches[nextNotch][c].peaking(hz, 24f, -15f, sr)
                nextNotch = (nextNotch + 1) % 6
            }
            persistence = 0
        }
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        if (eqIn) {
            for (b in 0 until 31) {
                if (!active[b]) continue
                val fl = bands[b][0]
                val fr = bands[b][1]
                for (i in 0 until n) {
                    l[i] = fl.process(l[i])
                    r[i] = fr.process(r[i])
                }
            }
        }
        if (fbq) {
            for (i in 0 until n) {
                collect[fill++] = (l[i] + r[i]) * 0.5f
                if (fill == 4096) {
                    hunt()
                    fill = 0
                }
                for (k in 0 until 6) {
                    if (notchHz[k] > 0f) {
                        l[i] = notches[k][0].process(l[i])
                        r[i] = notches[k][1].process(r[i])
                    }
                }
            }
        }
        if (comp) {
            val threshold = dbToLin(-18f)
            for (i in 0 until n) {
                val e = compEnv.process(max(abs(l[i]), abs(r[i])))
                val g = if (e > threshold) dbToLin((linToDb(threshold) - linToDb(e)) * 0.5f) else 1f
                l[i] *= g * 1.25f
                r[i] *= g * 1.25f
            }
        }
        if (limit) {
            val ceiling = dbToLin(-3f)
            for (i in 0 until n) {
                val e = limEnv.process(max(abs(l[i]), abs(r[i])))
                if (e > ceiling) {
                    val g = ceiling / e
                    l[i] *= g
                    r[i] *= g
                }
            }
        }
    }
}

// ───────────────────── 4. SONIC ENHANCER ─────────────────────
/** Tres vías con alineación: graves +2.5 ms, medios +1.2 ms, agudos sin retardo. */
class SonicEnhancer(private val sr: Float) : RackModule() {
    private class Channel(sr: Float) {
        val lp = LR4(false).apply { set(150f, sr) }
        val hp = LR4(true).apply { set(150f, sr) }
        val midLp = LR4(false).apply { set(2400f, sr) }
        val highHp = LR4(true).apply { set(2400f, sr) }
        val lowDelay = DelayLine((sr * 0.01f).toInt())
        val midDelay = DelayLine((sr * 0.01f).toInt())
        val env = Envelope().apply { set(5f, 80f, sr) }
        var lowGain = 1f
        var highGain = 1f
    }

    private val ch = arrayOf(Channel(sr), Channel(sr))
    private val lowSamples = (sr * 0.0025f).toInt()
    private val midSamples = (sr * 0.0012f).toInt()

    override fun update(p: RackParams) {
        ch[0].lowGain = dbToLin(p.bbeContourA * 10f)
        ch[0].highGain = dbToLin(p.bbeProcessA * 10f)
        ch[1].lowGain = dbToLin((if (p.bbeLink) p.bbeContourA else p.bbeContourB) * 10f)
        ch[1].highGain = dbToLin((if (p.bbeLink) p.bbeProcessA else p.bbeProcessB) * 10f)
    }

    private fun run(c: Channel, buf: FloatArray, n: Int): Float {
        var peak = 0f
        for (i in 0 until n) {
            val x = buf[i]
            val low = c.lp.process(x)
            val rest = c.hp.process(x)
            val mid = c.midLp.process(rest)
            val high = c.highHp.process(rest)
            // El realce de agudos cede en pasajes fuertes (control dinámico).
            val e = c.env.process(high)
            val dynamic = 1f + (c.highGain - 1f) / (1f + e * 4f)
            buf[i] = c.lowDelay.process(low, lowSamples) * c.lowGain +
                c.midDelay.process(mid, midSamples) +
                high * dynamic
            peak = max(peak, abs(buf[i]))
        }
        return peak
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        Telemetry.bbe = max(run(ch[0], l, n), run(ch[1], r, n))
    }
}

// ───────────────────── 5. CRYSTALIZER + AMBIENCE ─────────────────────
class Crystalizer(private val sr: Float) : RackModule() {
    private val mud = stereoBiquad()
    private val presence = stereoBiquad()
    private val airShelf = stereoBiquad()
    private val excHp = stereoBiquad()
    private val damp = stereoBiquad()
    private val delay = arrayOf(DelayLine((sr * 0.45f).toInt()), DelayLine((sr * 0.45f).toInt()))
    private val feedback = FloatArray(2)
    private var excite = 0f
    private var mix = 0f
    private var time = 0
    private var activity = 0f

    override fun update(p: RackParams) {
        for (c in 0..1) {
            mud[c].peaking(280f, 1.0f, -6f * p.cryClarity, sr)
            presence[c].peaking(3500f, 0.9f, 6f * p.cryPresence, sr)
            airShelf[c].highShelf(11000f, 7f * p.cryAir, sr)
            excHp[c].highPass(5000f, 0.7f, sr)
            damp[c].lowPass(5000f, 0.7f, sr)
        }
        excite = p.cryAir * 0.4f
        mix = p.ambMix * 0.5f
        time = (p.ambTimeMs * 0.001f * sr).toInt()
    }

    private fun one(x: Float, c: Int): Float {
        val h = excHp[c].process(x)
        val harm = h * abs(h) * 2.5f
        activity = max(activity, abs(h))
        val y = airShelf[c].process(presence[c].process(mud[c].process(x))) + harm * excite
        // El canal derecho usa 23 % más de tiempo para abrir la imagen estéreo.
        val wet = delay[c].process(y + feedback[c] * 0.3f, if (c == 0) time else (time * 1.23f).toInt())
        feedback[c] = damp[c].process(wet)
        return y + feedback[c] * mix
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        activity = 0f
        for (i in 0 until n) {
            l[i] = one(l[i], 0)
            r[i] = one(r[i], 1)
        }
        Telemetry.crystal = activity
    }
}

// ───────────────────── 6. CROSSOVER ESTÉREO ─────────────────────
class StereoCrossover(private val sr: Float) : RackModule() {
    private class Channel {
        val lp1 = LR4(false)
        val hp1 = LR4(true)
        val lp2 = LR4(false)
        val hp2 = LR4(true)
        val apLp = LR4(false)
        val apHp = LR4(true)
    }

    private val ch = arrayOf(Channel(), Channel())
    private var input = 1f
    private var low = 1f
    private var mid = 1f
    private var high = 1f
    private var three = false
    private var solo = 0

    override fun update(p: RackParams) {
        val f2 = max(p.xHighHz, p.xLowHz * 2f)
        for (c in ch) {
            c.lp1.set(p.xLowHz, sr); c.hp1.set(p.xLowHz, sr)
            c.lp2.set(f2, sr); c.hp2.set(f2, sr)
            c.apLp.set(f2, sr); c.apHp.set(f2, sr)
        }
        input = dbToLin(p.xGainDb)
        low = dbToLin(p.xLowDb)
        mid = dbToLin(p.xMidDb)
        high = dbToLin(p.xHighDb)
        three = p.xThreeWay
        solo = p.xSolo
    }

    private fun run(c: Channel, buf: FloatArray, n: Int) {
        for (i in 0 until n) {
            val x = buf[i] * input
            var lo = c.lp1.process(x)
            val upper = c.hp1.process(x)
            var md = 0f
            var hi = upper
            if (three) {
                // All-pass en graves para que las tres vías sumen planas.
                lo = c.apLp.process(lo) + c.apHp.process(lo)
                md = c.lp2.process(upper)
                hi = c.hp2.process(upper)
            }
            buf[i] = when (solo) {
                1 -> lo * low
                2 -> md * mid
                3 -> hi * high
                else -> lo * low + md * mid + hi * high
            }
        }
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        run(ch[0], l, n)
        run(ch[1], r, n)
    }
}

// ───────────────────── 8. MEGAMIX AGC ─────────────────────
class MegamixAgc(private val sr: Float) : RackModule() {
    private val sidechain = Biquad().highPass(100f, 0.7f, sr)
    private val rmsCoef = timeCoef(400f, sr)
    private var power = 0f
    private var gainDb = 0f
    private var linear = 1f
    private var target = -16f
    private var maxBoost = 6f
    private var up = 0f
    private var down = 0f

    override fun update(p: RackParams) {
        target = p.agcTargetDb
        maxBoost = p.agcMaxBoostDb
        up = timeCoef(6000f - 5000f * p.agcSpeed, sr)
        down = timeCoef(2000f - 1600f * p.agcSpeed, sr)
    }

    override fun process(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            val s = sidechain.process((l[i] + r[i]) * 0.5f)
            power = s * s + rmsCoef * (power - s * s)
            if (i % 32 == 0) {
                val level = 10f * kotlin.math.log10(max(power, 1e-10f))
                // Compuerta: en silencio la ganancia se queda donde está.
                if (level > -48f) {
                    val wanted = (target - level).coerceIn(-12f, maxBoost)
                    val c = if (wanted > gainDb) up else down
                    var k = 1f
                    repeat(32) { k *= c }
                    gainDb = wanted + k * (gainDb - wanted)
                }
                linear = dbToLin(min(gainDb, maxBoost))
            }
            l[i] *= linear
            r[i] *= linear
        }
        Telemetry.agcDb = gainDb
    }
}

// ───────────────────── 7. AI SMART LIMITER ─────────────────────
/**
 * Limitador con anticipación de 4 ms y techo de -0.3 dBFS.
 * El techo se respeta siempre; el módulo apagado solo quita threshold y ratio.
 */
class SmartLimiter(private val sr: Float) {
    private val look = (sr * 0.004f).toInt()
    private val ceiling = dbToLin(-0.3f)
    private val dl = DelayLine(look + 1)
    private val dr = DelayLine(look + 1)
    private val qValue = FloatArray(look + 1)
    private val qIndex = LongArray(look + 1)
    private var head = 0
    private var size = 0
    private var t = 0L
    private var held = 1f
    private val avg = FloatArray(look) { 1f }
    private var avgSum = look.toDouble()
    private var avgPos = 0
    private var threshold = 1f
    private var release = 0f
    private var slope = 1f
    private var enabled = true
    private var scopeCount = 0
    private var scopePeak = 0f
    private var scopeGain = 1f

    fun update(p: RackParams) {
        enabled = p.on(Mod.LIMITER)
        threshold = dbToLin(p.limThresholdDb)
        release = timeCoef(p.limReleaseMs, sr)
        slope = 1f - 1f / max(p.limRatio, 1f)
    }

    private fun required(peak: Float): Float {
        var g = 1f
        if (enabled && peak > threshold) g = dbToLin(-(linToDb(peak) - linToDb(threshold)) * slope)
        if (peak * g > ceiling) g = ceiling / peak
        return g
    }

    fun process(l: FloatArray, r: FloatArray, n: Int) {
        val cap = look + 1
        var minGain = 1f
        val scopeStep = (sr / 40f).toInt()
        for (i in 0 until n) {
            val peak = max(abs(l[i]), abs(r[i]))
            val g = required(peak)
            // Mínimo deslizante sobre la ventana de anticipación.
            while (size > 0 && qValue[(head + size - 1) % cap] >= g) size--
            qValue[(head + size) % cap] = g
            qIndex[(head + size) % cap] = t
            size++
            if (qIndex[head] <= t - cap) {
                head = (head + 1) % cap
                size--
            }
            t++
            val lowest = qValue[head]
            held = if (lowest < held) lowest else lowest + release * (held - lowest)
            avgSum += (held - avg[avgPos]).toDouble()
            avg[avgPos] = held
            avgPos = (avgPos + 1) % look
            val smooth = (avgSum / look).toFloat()
            l[i] = (dl.process(l[i], look) * smooth).coerceIn(-ceiling, ceiling)
            r[i] = (dr.process(r[i], look) * smooth).coerceIn(-ceiling, ceiling)
            minGain = min(minGain, smooth)
            scopePeak = max(scopePeak, max(abs(l[i]), abs(r[i])))
            scopeGain = min(scopeGain, smooth)
            if (++scopeCount >= scopeStep) {
                val pos = Telemetry.scopePos
                Telemetry.scopeEnv[pos] = scopePeak
                Telemetry.scopeGr[pos] = -linToDb(scopeGain)
                Telemetry.scopePos = (pos + 1) % Telemetry.SCOPE
                scopeCount = 0
                scopePeak = 0f
                scopeGain = 1f
            }
        }
        Telemetry.limiterGrDb = -linToDb(minGain)
    }
}
