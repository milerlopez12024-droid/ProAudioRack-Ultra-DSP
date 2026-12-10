package com.jesuscazares.proaudiorack.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jesuscazares.proaudiorack.audio.RackStore
import com.jesuscazares.proaudiorack.dsp.Mod
import com.jesuscazares.proaudiorack.dsp.RackParams
import com.jesuscazares.proaudiorack.dsp.Telemetry
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

private fun set(change: (RackParams) -> RackParams) = RackStore.update(change)
private fun pct(v: Float) = "${(v * 100).roundToInt()} %"
private fun db(v: Float) = "%+.1f dB".format(v)
private fun hz(v: Float) = if (v >= 1000f) "%.2f kHz".format(v / 1000f) else "${v.roundToInt()} Hz"

@Composable
private fun Power(module: Int, onText: String, offText: String = "BYPASS") {
    val on = RackStore.params.power[module]
    HwButton(if (on) onText else offText, on) {
        set { s -> s.copy(power = s.power.mapIndexed { k, v -> if (k == module) !v else v }) }
    }
}

// ───────── 1 ─────────
@Composable
fun AiEqUnit() {
    val p = RackStore.params
    val skin = LocalSkin.current
    RackUnit("AI AUTO-EQ", "RESTAURADOR ESPECTRAL • MOTORIZED", p.on(Mod.AI), { Power(Mod.AI, "AI AUTO-EQ: ON", "AI AUTO-EQ: BYP") }) {
        Screen(96.dp, Modifier.fillMaxWidth()) {
            val slot = size.width / 4
            for (i in 0..3) {
                val x = slot * i + slot / 2
                drawRect(skin.glow.copy(alpha = 0.15f), Offset(x - 2f, 0f), Size(4f, size.height))
                val y = size.height * (1f - Telemetry.aiGains[i] / 8f).coerceIn(0.06f, 0.94f)
                drawRect(skin.glow.copy(alpha = 0.4f), Offset(x - 2f, y), Size(4f, size.height - y))
                // Fader motorizado.
                drawRoundRect(Color(0xFFD9DCE1), Offset(x - 18f, y - 7f), Size(36f, 14f), CornerRadius(4f))
                drawRect(Color.Black, Offset(x - 18f, y - 1f), Size(36f, 2f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("SUB-GEN", "WARMTH", "CLARITY", "AIR-GEN").forEachIndexed { i, name ->
                Readout(Modifier.weight(1f), size = 9.sp, align = TextAlign.Center) {
                    "$name ${"%+.1f".format(Telemetry.aiGains[i])}"
                }
            }
        }
        KnobRow {
            Knob("INPUT TRIM", p.inputTrimDb, -12f, 6f, -4f, db(p.inputTrimDb)) { v -> set { it.copy(inputTrimDb = v) } }
            Knob("AI SENS", p.aiSens, 0f, 1f, 0.4f, pct(p.aiSens)) { v -> set { it.copy(aiSens = v) } }
        }
    }
}

// ───────── 2 ─────────
@Composable
fun SubUnit() {
    val p = RackStore.params
    val skin = LocalSkin.current
    RackUnit("SUB RESTORER", "RECONSTRUCCIÓN DE SUBGRAVES", p.on(Mod.EPICENTER), { Power(Mod.EPICENTER, "ACTIVE") }) {
        Screen(90.dp, Modifier.fillMaxWidth()) {
            // Curva de la banda sintetizada, 15 a 200 Hz en escala logarítmica.
            val live = (Telemetry.epicenter * 3f).coerceIn(0f, 1f)
            val width = 0.28f + p.epWide * 0.55f
            val path = Path()
            val steps = 80
            for (i in 0..steps) {
                val f = 15f * exp(ln(200f / 15f) * i / steps)
                val d = ln(f / p.epSweepHz) / width
                val height = exp(-d * d) * (0.15f + p.epEffect * 0.5f + live * 0.35f)
                val x = size.width * i / steps
                val y = size.height * (1f - height)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, skin.glow, style = Stroke(3.dp.toPx()))
            path.lineTo(size.width, size.height)
            path.lineTo(0f, size.height)
            path.close()
            drawPath(path, skin.glow.copy(alpha = 0.18f + live * 0.25f))
        }
        KnobRow {
            Knob("WIDE", p.epWide, 0f, 1f, 0.5f, pct(p.epWide)) { v -> set { it.copy(epWide = v) } }
            Knob("SWEEP", p.epSweepHz, 27f, 63f, 40f, hz(p.epSweepHz)) { v -> set { it.copy(epSweepHz = v) } }
            Knob("EFFECT", p.epEffect, 0f, 1f, 0.4f, pct(p.epEffect)) { v -> set { it.copy(epEffect = v) } }
            Knob("SUB LEVEL", p.epSub, 0f, 1f, 0.5f, pct(p.epSub)) { v -> set { it.copy(epSub = v) } }
        }
    }
}

// ───────── 3 ─────────
@Composable
private fun Faders() {
    val p = RackStore.params
    val skin = LocalSkin.current
    val range = if (p.eqRange12) 12f else 6f
    Box(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .padding(top = 6.dp)
            .pointerInput(range) {
                // Arrastrar dibuja la curva; se consume el gesto para que la lista no se mueva.
                awaitEachGesture {
                    fun apply(position: Offset) {
                        val band = (position.x / size.width * 31).toInt().coerceIn(0, 30)
                        val raw = (0.5f - position.y / size.height) * 2f * range
                        val gain = ((raw * 2).roundToInt() / 2f).coerceIn(-range, range)
                        set { s -> s.copy(eqGains = s.eqGains.mapIndexed { k, v -> if (k == band) gain else v }) }
                    }
                    val down = awaitFirstDown()
                    down.consume()
                    apply(down.position)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        apply(change.position)
                    }
                }
            }
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val slot = size.width / 31
            drawRect(skin.dim.copy(alpha = 0.6f), Offset(0f, size.height / 2), Size(size.width, 1f))
            for (b in 0 until 31) {
                val x = slot * b + slot / 2
                drawRect(Color(0xFF050505), Offset(x - 2f, 0f), Size(4f, size.height))
                val gain = p.eqGains[b].coerceIn(-range, range)
                val y = (size.height / 2 - gain / range * size.height * 0.46f)
                drawRoundRect(Color(0xFF1B1C1F), Offset(x - slot * 0.4f, y - 9f), Size(slot * 0.8f, 18f), CornerRadius(3f))
                drawRect(skin.accent, Offset(x - slot * 0.4f, y - 2f), Size(slot * 0.8f, 4f))
            }
        }
    }
    Row(Modifier.fillMaxWidth()) {
        for (label in listOf("20", "63", "200", "630", "2k", "6.3k", "20k")) {
            Label(label, Modifier.weight(1f), color = skin.dim, size = 8.sp, mono = true, align = TextAlign.Center)
        }
    }
}

@Composable
fun EqUnit() {
    val p = RackStore.params
    RackUnit("31-BAND GRAPHIC EQ + RTA", "ANTI-FEEDBACK • COMP • LIMITER", p.on(Mod.EQ), { Power(Mod.EQ, "ACTIVE") }) {
        Screen(100.dp, Modifier.fillMaxWidth()) {
            val meters = 20.dp.toPx()
            val area = size.width - meters * 2
            val slot = area / 31
            for (b in 0 until 31) {
                val level = ((Telemetry.spectrum[b] + 70f) / 70f).coerceIn(0f, 1f)
                val color = when {
                    b < 10 -> Color(0xFFFF4D5A)
                    b < 21 -> Color(0xFF3DFF8B)
                    else -> Color(0xFF38C8FF)
                }
                var k = 0
                while (k < 14) {
                    val on = level * 14 > k
                    drawRect(
                        if (on) color else color.copy(alpha = 0.1f),
                        Offset(meters + b * slot, size.height - (k + 1) * size.height / 14),
                        Size(slot - 2f, size.height / 14 - 2f)
                    )
                    k++
                }
            }
            val input = meterPosition(maxOf(Telemetry.inL, Telemetry.inR))
            val output = meterPosition(maxOf(Telemetry.outL, Telemetry.outR))
            drawRect(Color(0xFFFFE02E), Offset(0f, size.height * (1 - input)), Size(meters * 0.6f, size.height * input))
            drawRect(Color(0xFF2EE66B), Offset(size.width - meters * 0.6f, size.height * (1 - output)), Size(meters * 0.6f, size.height * output))
        }
        Row(Modifier.fillMaxWidth()) {
            Label("INPUT", Modifier.weight(1f), size = 8.sp)
            Label("L / M / H", Modifier.weight(1f), size = 8.sp, align = TextAlign.Center)
            Label("OUTPUT", Modifier.weight(1f), size = 8.sp, align = TextAlign.End)
        }
        Faders()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            HwButton("FLAT", false, Modifier.weight(1f)) { set { it.copy(eqGains = List(31) { 0f }) } }
            Gap(4.dp)
            HwButton(if (p.eqRange12) "±12dB" else "±6dB", p.eqRange12, Modifier.weight(1f)) { set { it.copy(eqRange12 = !it.eqRange12) } }
            Gap(4.dp)
            HwButton("EQ IN", p.eqIn, Modifier.weight(1f)) { set { it.copy(eqIn = !it.eqIn) } }
            Gap(4.dp)
            HwButton("XOVER", p.power[Mod.XOVER], Modifier.weight(1f)) {
                set { s -> s.copy(power = s.power.mapIndexed { k, v -> if (k == Mod.XOVER) !v else v }) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            HwButton("ANTI-FEEDBACK", p.fbq, Modifier.weight(1.8f)) { set { it.copy(fbq = !it.fbq) } }
            Gap(4.dp)
            HwButton("COMP", p.eqComp, Modifier.weight(1f)) { set { it.copy(eqComp = !it.eqComp) } }
            Gap(4.dp)
            HwButton("LIMITER", p.eqLimiter, Modifier.weight(1f)) { set { it.copy(eqLimiter = !it.eqLimiter) } }
        }
        Readout(Modifier.padding(top = 4.dp), size = 9.sp) {
            val list = Telemetry.notchHz.filter { it > 0f }
            if (list.isEmpty()) "NOTCH: —" else "NOTCH: " + list.joinToString { "${it.roundToInt()}Hz" }
        }
    }
}

// ───────── 4 ─────────
@Composable
fun EnhancerUnit() {
    val p = RackStore.params
    val b = if (p.bbeLink) p.bbeContourA else p.bbeContourB
    val bp = if (p.bbeLink) p.bbeProcessA else p.bbeProcessB
    RackUnit("SONIC ENHANCER", "FASE: LOW 2.5ms • MID 1.2ms • 10ms XFADE", p.on(Mod.BBE), { Power(Mod.BBE, "PROCESS IN") }) {
        Screen(30.dp, Modifier.fillMaxWidth()) {
            ledBar(meterPosition(Telemetry.bbe), 0f, size.height)
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Label("CHANNEL A (L)", Modifier.weight(1f), align = TextAlign.Center)
            Label("CHANNEL B (R)", Modifier.weight(1f), align = TextAlign.Center)
        }
        KnobRow {
            Knob("LOW CONTOUR", p.bbeContourA, 0f, 1f, 0.35f, db(p.bbeContourA * 10)) { v -> set { it.copy(bbeContourA = v) } }
            Knob("PROCESS", p.bbeProcessA, 0f, 1f, 0.35f, db(p.bbeProcessA * 10)) { v -> set { it.copy(bbeProcessA = v) } }
            Knob("LOW CONTOUR", b, 0f, 1f, 0.35f, db(b * 10)) { v -> set { it.copy(bbeContourB = v, bbeLink = false) } }
            Knob("PROCESS", bp, 0f, 1f, 0.35f, db(bp * 10)) { v -> set { it.copy(bbeProcessB = v, bbeLink = false) } }
        }
        HwButton("LINK A+B", p.bbeLink, Modifier.fillMaxWidth().padding(top = 6.dp)) {
            set { it.copy(bbeLink = !it.bbeLink, bbeContourB = it.bbeContourA, bbeProcessB = it.bbeProcessA) }
        }
    }
}

// ───────── 5 ─────────
@Composable
fun CrystalUnit() {
    val p = RackStore.params
    val skin = LocalSkin.current
    RackUnit("CRYSTALIZER HD + AMBIENCE", "EXCITADOR ARMÓNICO • DELAY ESTÉREO", p.on(Mod.CRYSTAL), { Power(Mod.CRYSTAL, "CRYSTAL: ON", "CRYSTAL: BYP") }) {
        Screen(30.dp, Modifier.fillMaxWidth()) {
            val level = (Telemetry.crystal * 3f).coerceIn(0f, 1f)
            val half = size.width / 2 * level
            drawRect(skin.glow, Offset(size.width / 2 - half, 0f), Size(half * 2, size.height))
            var x = 0f
            while (x < size.width) {
                drawRect(skin.screen, Offset(x, 0f), Size(3f, size.height))
                x += 14f
            }
        }
        KnobRow {
            Knob("CLARITY 280Hz", p.cryClarity, 0f, 1f, 0.35f, pct(p.cryClarity)) { v -> set { it.copy(cryClarity = v) } }
            Knob("AIR / BRILL.", p.cryAir, 0f, 1f, 0.3f, pct(p.cryAir)) { v -> set { it.copy(cryAir = v) } }
            Knob("PRESENCE", p.cryPresence, 0f, 1f, 0.25f, pct(p.cryPresence)) { v -> set { it.copy(cryPresence = v) } }
        }
        KnobRow {
            Knob("AMBIENCE", p.ambMix, 0f, 1f, 0f, pct(p.ambMix), diameter = 44.dp) { v -> set { it.copy(ambMix = v) } }
            Knob("DELAY TIME", p.ambTimeMs, 14f, 350f, 90f, "${p.ambTimeMs.roundToInt()} ms", diameter = 44.dp) { v -> set { it.copy(ambTimeMs = v) } }
        }
    }
}

// ───────── 6 ─────────
@Composable
fun CrossoverUnit() {
    val p = RackStore.params
    RackUnit("STEREO CROSSOVER", "LINKWITZ-RILEY 24 dB/oct • 2 / 3 VÍAS", p.on(Mod.XOVER), { Power(Mod.XOVER, "ACTIVE") }) {
        Row(Modifier.fillMaxWidth()) {
            HwButton("2-WAY", !p.xThreeWay, Modifier.weight(1f)) { set { it.copy(xThreeWay = false, xSolo = 0) } }
            Gap(4.dp)
            HwButton("3-WAY", p.xThreeWay, Modifier.weight(1f)) { set { it.copy(xThreeWay = true) } }
        }
        KnobRow {
            Knob("INPUT GAIN", p.xGainDb, -12f, 12f, 0f, db(p.xGainDb)) { v -> set { it.copy(xGainDb = v) } }
            Knob("XOVER LOW", p.xLowHz, 50f, 500f, 120f, hz(p.xLowHz)) { v -> set { it.copy(xLowHz = v) } }
            Knob("XOVER HIGH", p.xHighHz, 1000f, 8000f, 3200f, if (p.xThreeWay) hz(p.xHighHz) else "—") { v -> set { it.copy(xHighHz = v) } }
        }
        KnobRow {
            Knob("LOW OUTPUT", p.xLowDb, -24f, 6f, 0f, db(p.xLowDb)) { v -> set { it.copy(xLowDb = v) } }
            Knob("MID OUTPUT", p.xMidDb, -24f, 6f, 0f, if (p.xThreeWay) db(p.xMidDb) else "—") { v -> set { it.copy(xMidDb = v) } }
            Knob("HIGH OUTPUT", p.xHighDb, -24f, 6f, 0f, db(p.xHighDb)) { v -> set { it.copy(xHighDb = v) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf("FULL", "SUB OUT", "MID", "HIGH").forEachIndexed { i, name ->
                if (i > 0) Gap(4.dp)
                HwButton(name, p.xSolo == i, Modifier.weight(1f)) {
                    if (i != 2 || p.xThreeWay) set { it.copy(xSolo = i) }
                }
            }
        }
    }
}

// ───────── 7 ─────────
@Composable
fun LimiterUnit() {
    val p = RackStore.params
    val skin = LocalSkin.current
    RackUnit("PRO RACK • AI SMART LIMITER", "TECHO -0.3 dBFS • LOOKAHEAD 4 ms", p.on(Mod.LIMITER), { Power(Mod.LIMITER, "ACTIVE") }) {
        Screen(40.dp, Modifier.fillMaxWidth()) {
            val h = size.height * 0.4f
            ledBar(meterPosition(Telemetry.outL), 0f, h)
            ledBar(meterPosition(Telemetry.outR), size.height - h, h)
        }
        Screen(80.dp, Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val slot = size.width / Telemetry.SCOPE
            val start = Telemetry.scopePos
            for (i in 0 until Telemetry.SCOPE) {
                val k = (start + i) % Telemetry.SCOPE
                val env = Telemetry.scopeEnv[k].coerceIn(0f, 1f) * size.height
                drawRect(skin.glow.copy(alpha = 0.55f), Offset(i * slot, (size.height - env) / 2), Size(slot, env))
                val gr = (Telemetry.scopeGr[k] / 12f).coerceIn(0f, 1f) * size.height
                drawRect(Color(0xFFFF3B30), Offset(i * slot, 0f), Size(slot, gr))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Readout(Modifier.weight(1f)) { "GR -%.1f dB".format(Telemetry.limiterGrDb) }
            Readout(Modifier.weight(1f), align = TextAlign.End) { "%.1f LUFS".format(Telemetry.lufs) }
        }
        KnobRow {
            Knob("THRESHOLD", p.limThresholdDb, -18f, -0.3f, -3f, db(p.limThresholdDb)) { v -> set { it.copy(limThresholdDb = v) } }
            Knob("RELEASE", p.limReleaseMs, 30f, 800f, 180f, "${p.limReleaseMs.roundToInt()} ms") { v -> set { it.copy(limReleaseMs = v) } }
            Knob("RATIO", p.limRatio, 2f, 20f, 20f, "%.0f:1".format(p.limRatio)) { v -> set { it.copy(limRatio = v) } }
        }
    }
}

// ───────── 8 ─────────
@Composable
fun AgcUnit() {
    val p = RackStore.params
    RackUnit("MEGAMIX AGC", "AUTO-LEVELER • SIDECHAIN HP 100 Hz", p.on(Mod.AGC), { Power(Mod.AGC, "ACTIVE") }) {
        Screen(30.dp, Modifier.fillMaxWidth()) {
            val mid = size.width / 2
            val gain = if (p.on(Mod.AGC)) Telemetry.agcDb else 0f
            val length = (kotlin.math.abs(gain) / 12f).coerceIn(0f, 1f) * mid
            if (gain < 0) drawRect(Color(0xFFFFB02E), Offset(mid - length, 0f), Size(length, size.height))
            else drawRect(Color(0xFF25D9F5), Offset(mid, 0f), Size(length, size.height))
            drawRect(Color.White, Offset(mid - 1f, 0f), Size(2f, size.height))
        }
        Row(Modifier.fillMaxWidth()) {
            Label("-dB TRIM", Modifier.weight(1f), color = Color(0xFFFFB02E), size = 9.sp)
            Readout(Modifier.weight(1f), align = TextAlign.Center) { "%+.1f dB".format(Telemetry.agcDb) }
            Label("+dB BOOST", Modifier.weight(1f), color = Color(0xFF25D9F5), size = 9.sp, align = TextAlign.End)
        }
        KnobRow {
            Knob("TARGET LEVEL", p.agcTargetDb, -28f, -8f, -16f, db(p.agcTargetDb)) { v -> set { it.copy(agcTargetDb = v) } }
            Knob("SPEED", p.agcSpeed, 0f, 1f, 0.3f, pct(p.agcSpeed)) { v -> set { it.copy(agcSpeed = v) } }
            Knob("MAX BOOST", p.agcMaxBoostDb, 0f, 12f, 6f, db(p.agcMaxBoostDb)) { v -> set { it.copy(agcMaxBoostDb = v) } }
        }
    }
}
