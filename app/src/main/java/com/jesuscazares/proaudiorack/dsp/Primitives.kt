package com.jesuscazares.proaudiorack.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
fun linToDb(lin: Float): Float = 20f * log10(max(lin, 1e-6f))

/** Coeficiente de suavizado de un polo para una constante de tiempo en ms. */
fun timeCoef(ms: Float, sampleRate: Float): Float = exp(-1f / (max(ms, 0.01f) * 0.001f * sampleRate))

/** Biquad RBJ (forma directa II transpuesta) con estado en doble precisión. */
class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y.toFloat()
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double): Biquad {
        b0 = nb0 / na0
        b1 = nb1 / na0
        b2 = nb2 / na0
        a1 = na1 / na0
        a2 = na2 / na0
        return this
    }

    private fun w(f: Float, sr: Float): Double = 2.0 * PI * min(f, sr * 0.45f) / sr

    fun lowPass(f: Float, q: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val al = sin(w(f, sr)) / (2 * q)
        return set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun highPass(f: Float, q: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val al = sin(w(f, sr)) / (2 * q)
        return set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun bandPass(f: Float, q: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val al = sin(w(f, sr)) / (2 * q)
        return set(al, 0.0, -al, 1 + al, -2 * c, 1 - al)
    }

    fun peaking(f: Float, q: Float, gainDb: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val al = sin(w(f, sr)) / (2 * q)
        val a = 10.0.pow(gainDb / 40.0)
        return set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    fun lowShelf(f: Float, gainDb: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val a = 10.0.pow(gainDb / 40.0)
        val k = 2 * sqrt(a) * (sin(w(f, sr)) / 2 * sqrt(2.0))
        return set(
            a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
            (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k
        )
    }

    fun highShelf(f: Float, gainDb: Float, sr: Float): Biquad {
        val c = cos(w(f, sr))
        val a = 10.0.pow(gainDb / 40.0)
        val k = 2 * sqrt(a) * (sin(w(f, sr)) / 2 * sqrt(2.0))
        return set(
            a * ((a + 1) + (a - 1) * c + k), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - k),
            (a + 1) - (a - 1) * c + k, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - k
        )
    }
}

fun stereoBiquad(): Array<Biquad> = arrayOf(Biquad(), Biquad())

/** Linkwitz-Riley 24 dB/oct: dos Butterworth en cascada. */
class LR4(private val high: Boolean) {
    private val a = Biquad()
    private val b = Biquad()
    fun set(f: Float, sr: Float) {
        if (high) {
            a.highPass(f, 0.7071f, sr); b.highPass(f, 0.7071f, sr)
        } else {
            a.lowPass(f, 0.7071f, sr); b.lowPass(f, 0.7071f, sr)
        }
    }
    fun process(x: Float): Float = b.process(a.process(x))
    fun reset() { a.reset(); b.reset() }
}

class DelayLine(capacity: Int) {
    private val buf = FloatArray(capacity)
    private var w = 0
    fun process(x: Float, delaySamples: Int): Float {
        buf[w] = x
        var r = w - min(delaySamples, buf.size - 1)
        if (r < 0) r += buf.size
        w = (w + 1) % buf.size
        return buf[r]
    }
    fun reset() { buf.fill(0f); w = 0 }
}

class Envelope(private var attack: Float = 0f, private var release: Float = 0f) {
    var value = 0f
        private set
    fun set(attackMs: Float, releaseMs: Float, sr: Float) {
        attack = timeCoef(attackMs, sr)
        release = timeCoef(releaseMs, sr)
    }
    fun process(x: Float): Float {
        val a = abs(x)
        val c = if (a > value) attack else release
        value = a + c * (value - a)
        return value
    }
    fun reset() { value = 0f }
}

/** FFT radix-2 en sitio. */
class Fft(val size: Int) {
    private val cosT = FloatArray(size / 2) { cos(2.0 * PI * it / size).toFloat() }
    private val sinT = FloatArray(size / 2) { sin(2.0 * PI * it / size).toFloat() }

    fun transform(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= size) {
            val step = size / len
            var i = 0
            while (i < size) {
                for (k in 0 until len / 2) {
                    val c = cosT[k * step]
                    val s = -sinT[k * step]
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
    }
}

val ISO_BANDS = floatArrayOf(
    20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
    800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
)
