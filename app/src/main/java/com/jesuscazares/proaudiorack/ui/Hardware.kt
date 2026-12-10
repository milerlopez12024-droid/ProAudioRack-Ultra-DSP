package com.jesuscazares.proaudiorack.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Carátula: colores de la placa, textos y pantallas. */
data class Skin(
    val name: String,
    val faceTop: Color,
    val faceBottom: Color,
    val ink: Color,
    val dim: Color,
    val accent: Color,
    val screen: Color,
    val glow: Color,
    val knob: Color
)

val SKINS = listOf(
    Skin(
        "1. STUDIO REAL RACK", Color(0xFF34343A), Color(0xFF17171B), Color(0xFFF0EEE8), Color(0xFF9C9A94),
        Color(0xFFFFB02E), Color(0xFF0B0D0A), Color(0xFFFFB02E), Color(0xFFB9BCC2)
    ),
    Skin(
        "2. PRO DIGITAL", Color(0xFF131C2A), Color(0xFF070B12), Color(0xFFDDF6FF), Color(0xFF6F93A8),
        Color(0xFF25D9F5), Color(0xFF02080D), Color(0xFF25D9F5), Color(0xFF3C4A5C)
    ),
    Skin(
        "3. ARCTIC SILVER", Color(0xFFE4E7EA), Color(0xFFA9AFB6), Color(0xFF15181C), Color(0xFF454B53),
        Color(0xFF0868C9), Color(0xFF0C1A24), Color(0xFF7FDBFF), Color(0xFFD8DCE0)
    )
)

val CRIMSON = Skin(
    "CRIMSON", Color(0xFFB0182C), Color(0xFF4E0812), Color(0xFFFFF1F2), Color(0xFFFFB3BA),
    Color(0xFFFF2A3B), Color(0xFF120204), Color(0xFFFF2A3B), Color(0xFF2A2A2E)
)

val LocalSkin = staticCompositionLocalOf { SKINS[0] }

/** Pulso de dibujo (cada cuadro) y de lectura numérica (10 Hz). */
val LocalFrame = staticCompositionLocalOf<State<Long>> { mutableStateOf(0L) }
val LocalTick = staticCompositionLocalOf<State<Int>> { mutableStateOf(0) }

@Composable
fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalSkin.current.ink,
    size: TextUnit = 10.sp,
    bold: Boolean = true,
    mono: Boolean = false,
    glow: Boolean = false,
    align: TextAlign = TextAlign.Start
) {
    BasicText(
        text = text,
        modifier = modifier,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
            fontFeatureSettings = "tnum",
            textAlign = align,
            shadow = if (glow) Shadow(color, Offset.Zero, 14f) else null
        )
    )
}

/** Número en vivo: solo este texto se recompone. */
@Composable
fun Readout(
    modifier: Modifier = Modifier,
    color: Color = LocalSkin.current.glow,
    size: TextUnit = 11.sp,
    align: TextAlign = TextAlign.Start,
    value: () -> String
) {
    val tick = LocalTick.current.value
    val text = if (tick >= 0) value() else ""
    Label(text, modifier, color = color, size = size, mono = true, glow = true, align = align)
}

private fun DrawScope.screw(center: Offset, radius: Float) {
    drawCircle(Color(0x99000000), radius * 1.15f, center + Offset(radius * 0.15f, radius * 0.3f))
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFFF4F4F4), Color(0xFF8D9096), Color(0xFF3A3C40)),
            center = center - Offset(radius * 0.35f, radius * 0.35f),
            radius = radius * 1.9f
        ),
        radius, center
    )
    val arm = radius * 0.6f
    val slot = Color(0xFF1B1C1F)
    drawLine(slot, center - Offset(arm, arm * 0.35f), center + Offset(arm, arm * 0.35f), radius * 0.28f, StrokeCap.Round)
    drawLine(slot, center - Offset(-arm * 0.35f, arm), center + Offset(-arm * 0.35f, arm), radius * 0.28f, StrokeCap.Round)
}

private fun Modifier.chassis(skin: Skin): Modifier = drawBehind {
    val rail = 20.dp.toPx()
    val faceSize = Size(size.width - rail * 2, size.height - 3.dp.toPx())
    // Placa de aluminio cepillado.
    drawRect(Brush.verticalGradient(listOf(skin.faceTop, skin.faceBottom)), Offset(rail, 0f), faceSize)
    var y = 2f
    var i = 0
    while (y < faceSize.height) {
        val tone = if ((i * 7) % 5 < 2) Color.White else Color.Black
        drawLine(tone.copy(alpha = 0.035f + (i % 3) * 0.012f), Offset(rail, y), Offset(size.width - rail, y), 1f)
        y += 3f
        i++
    }
    drawLine(Color.White.copy(alpha = 0.25f), Offset(rail, 1f), Offset(size.width - rail, 1f), 2f)
    drawRect(Color.Black, Offset(rail, faceSize.height), Size(faceSize.width, size.height - faceSize.height))
    // Rieles perforados.
    for (x in floatArrayOf(0f, size.width - rail)) {
        drawRect(
            Brush.horizontalGradient(listOf(Color(0xFF050506), Color(0xFF2A2A2E), Color(0xFF0B0B0D)), x, x + rail),
            Offset(x, 0f), Size(rail, size.height)
        )
        var h = 25.dp.toPx()
        while (h < size.height - 25.dp.toPx()) {
            drawRoundRect(Color.Black, Offset(x + rail * 0.3f, h), Size(rail * 0.4f, 7.dp.toPx()), CornerRadius(5f))
            h += 18.dp.toPx()
        }
        screw(Offset(x + rail / 2, 12.dp.toPx()), 6.dp.toPx())
        screw(Offset(x + rail / 2, size.height - 14.dp.toPx()), 6.dp.toPx())
    }
}

/** Unidad de rack con encabezado de altura fija. */
@Composable
fun RackUnit(
    title: String,
    subtitle: String,
    lit: Boolean = true,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val skin = LocalSkin.current
    Column(
        Modifier
            .fillMaxWidth()
            .chassis(skin)
            .padding(start = 28.dp, end = 28.dp, bottom = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            Led(if (lit) Color(0xFF39FF6A) else Color(0xFF3A1010), 8.dp)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Label(title, size = 13.sp)
                Label(subtitle, color = skin.dim, size = 9.sp, bold = false)
            }
            action()
        }
        content()
    }
}

@Composable
fun Led(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        drawCircle(color.copy(alpha = 0.3f), this.size.minDimension * 0.85f)
        drawCircle(color, this.size.minDimension * 0.45f)
        drawCircle(Color.White.copy(alpha = 0.5f), this.size.minDimension * 0.12f, center - Offset(2f, 2f))
    }
}

@Composable
fun HwButton(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalSkin.current.accent,
    textSize: TextUnit = 10.sp,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier
            .height(30.dp)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (active) listOf(color, color.copy(alpha = 0.65f))
                    else listOf(Color(0xFF4A4C52), Color(0xFF202125))
                )
            )
            .border(1.dp, Color.Black, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Label(text, color = if (active) Color(0xFF101010) else Color(0xFFE8E8E8), modifier = Modifier.padding(horizontal = 4.dp), size = textSize, align = TextAlign.Center)
    }
}

/** Interruptor basculante rojo iluminado. */
@Composable
fun Rocker(label: String, on: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    Column(modifier.clickable(onClick = onToggle), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(width = 24.dp, height = 42.dp)) {
            drawRoundRect(Color(0xFF050505), size = size, cornerRadius = CornerRadius(6f))
            val inset = 3.dp.toPx()
            val inner = Size(size.width - inset * 2, size.height - inset * 2)
            val top = if (on) Color(0xFFFF6B5E) else Color(0xFF4A0E0C)
            val bottom = if (on) Color(0xFFC20F0A) else Color(0xFF7A1512)
            drawRoundRect(Brush.verticalGradient(listOf(top, bottom)), Offset(inset, inset), inner, CornerRadius(4f))
            if (on) drawCircle(Color(0x55FF3020), size.width * 0.8f)
            drawLine(
                Color.White.copy(alpha = 0.9f), Offset(size.width / 2, size.height * 0.17f),
                Offset(size.width / 2, size.height * 0.36f), 2.dp.toPx()
            )
            drawCircle(Color.White.copy(alpha = 0.9f), 3.5.dp.toPx(), Offset(size.width / 2, size.height * 0.73f), style = Stroke(1.5.dp.toPx()))
        }
        Label(label, size = 9.sp)
    }
}

/**
 * Perilla metálica. Arrastra arriba/abajo (o a los lados) para girar; doble toque restablece.
 */
@Composable
fun Knob(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    reset: Float,
    text: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 54.dp,
    onChange: (Float) -> Unit
) {
    val skin = LocalSkin.current
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .size(diameter)
                .pointerInput(min, max) {
                    var drag = 0f
                    detectDragGestures(onDragStart = { drag = current }) { event, amount ->
                        event.consume()
                        drag = (drag + (amount.x - amount.y) / (180.dp.toPx()) * (max - min)).coerceIn(min, max)
                        change(drag)
                    }
                }
                .pointerInput(reset) { detectTapGestures(onDoubleTap = { change(reset) }) }
        ) {
            val r = size.minDimension / 2
            val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
            // Marcas de escala.
            for (i in 0..10) {
                val a = (135.0 + 27.0 * i) * PI / 180
                val lit = i / 10f <= fraction
                drawCircle(
                    if (lit) skin.accent else skin.dim.copy(alpha = 0.45f), 1.4.dp.toPx(),
                    center + Offset(cos(a).toFloat(), sin(a).toFloat()) * (r * 0.94f)
                )
            }
            val body = r * 0.78f
            drawCircle(Color.Black.copy(alpha = 0.55f), body, center + Offset(2.dp.toPx(), 4.dp.toPx()))
            drawCircle(Brush.linearGradient(listOf(Color(0xFF55575C), Color(0xFF0D0E10))), body)
            drawCircle(
                Brush.sweepGradient(
                    listOf(skin.knob, Color(0xFF55585E), Color.White, Color(0xFF6A6D73), skin.knob),
                    center = center
                ),
                body * 0.82f
            )
            for (k in 1..4) {
                drawCircle(Color.Black.copy(alpha = 0.07f), body * 0.82f * k / 5f, style = Stroke(1f))
            }
            val angle = (135.0 + 270.0 * fraction) * PI / 180
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(Color.Black, center + dir * (body * 0.2f), center + dir * (body * 0.8f), 5.dp.toPx(), StrokeCap.Round)
            drawLine(skin.accent, center + dir * (body * 0.35f), center + dir * (body * 0.76f), 2.5.dp.toPx(), StrokeCap.Round)
        }
        Label(label, size = 9.sp, align = TextAlign.Center)
        Label(text, color = skin.dim, size = 9.sp, mono = true, align = TextAlign.Center)
    }
}

@Composable
fun KnobRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) { content() }
}

/** Pantalla LCD/LED con bisel; [draw] se repinta en cada cuadro sin recomponer. */
@Composable
fun Screen(height: Dp, modifier: Modifier = Modifier, draw: DrawScope.() -> Unit) {
    val skin = LocalSkin.current
    val frame = LocalFrame.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier
            .height(height)
            .clip(shape)
            .background(skin.screen)
            .border(2.dp, Color(0xFF050505), shape)
            .padding(6.dp)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (frame.value >= 0) draw()
        }
    }
}

/** Barra LED segmentada horizontal. */
fun DrawScope.ledBar(level: Float, top: Float, height: Float, segments: Int = 24) {
    val gap = size.width / segments
    for (i in 0 until segments) {
        val color = when {
            i >= segments - 2 -> Color(0xFFFF2D2D)
            i >= segments - 5 -> Color(0xFFFF8A1F)
            i >= segments - 9 -> Color(0xFFFFE02E)
            else -> Color(0xFF2EE66B)
        }
        val on = level * segments > i + 0.1f
        drawRect(if (on) color else color.copy(alpha = 0.13f), Offset(i * gap, top), Size(min(gap - 2f, gap), height))
    }
}

/** Convierte pico lineal a posición de medidor (-48 dB a 0 dB). */
fun meterPosition(peak: Float): Float =
    ((20f * kotlin.math.log10(peak.coerceAtLeast(1e-5f)) + 48f) / 48f).coerceIn(0f, 1f)

@Composable
fun Gap(width: Dp = 6.dp) {
    Box(Modifier.width(width).height(width))
}
