package com.jesuscazares.proaudiorack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jesuscazares.proaudiorack.audio.RackStore
import com.jesuscazares.proaudiorack.dsp.Mod
import com.jesuscazares.proaudiorack.dsp.Telemetry

/** Módulo de energía (interruptores 1-8 = módulos, 9 = maestro) y selectores de página. */
@Composable
fun Header() {
    val p = RackStore.params
    val skin = LocalSkin.current
    RackUnit(
        title = "POWER CONTROL",
        subtitle = "1-8 MÓDULOS • 9 MAESTRO DSP",
        lit = p.master,
        action = {
            Readout(size = 10.sp) { "FLOAT32 DSP • ${"%.1f".format(Telemetry.sampleRate / 1000f)} kHz" }
        }
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in 0 until Mod.COUNT) {
                Rocker("${i + 1}", p.power[i]) {
                    RackStore.update { s -> s.copy(power = s.power.mapIndexed { k, v -> if (k == i) !v else v }) }
                }
            }
            Rocker("9", p.master) { RackStore.update { it.copy(master = !it.master) } }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(38.dp)
                .background(Color(0xFF0A0206), RoundedCornerShape(8.dp))
                .border(2.dp, Color(0xFFFF2A6D), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Label("BY. JESÚS CAZARES.", color = Color(0xFFFF7AB0), size = 19.sp, glow = true, align = TextAlign.Center)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            HwButton("LADO 1 • PROCESADO DSP", RackStore.page == 0, Modifier.weight(1f), textSize = 9.sp) { RackStore.page = 0 }
            Gap()
            HwButton("LADO 2 • CONTROLES", RackStore.page == 1, Modifier.weight(1f), color = CRIMSON.accent, textSize = 9.sp) {
                RackStore.page = 1
            }
        }
        if (RackStore.page == 0) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                SKINS.forEachIndexed { i, s ->
                    if (i > 0) Gap(4.dp)
                    HwButton(s.name, RackStore.skin == i, Modifier.weight(1f), color = skin.accent, textSize = 7.5.sp) { RackStore.skin = i }
                }
            }
        }
    }
}
