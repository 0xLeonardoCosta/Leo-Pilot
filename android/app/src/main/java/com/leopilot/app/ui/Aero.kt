package com.leopilot.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Estilo Frutiger Aero: céu, água e vidro brilhante — com contraste garantido para uso em campo.
 */
object Aero {
    val SkyTop = Color(0xFF0A5FB4)
    val Sky = Color(0xFF2EA8E8)
    val SkyLight = Color(0xFF9EE3FF)
    val Aqua = Color(0xFF00B4E6)
    val AquaDark = Color(0xFF0077B8)
    val Leaf = Color(0xFF5CCB3C)
    val LeafDark = Color(0xFF2E9A1E)
    val Sun = Color(0xFFFFB02E)
    val Ember = Color(0xFFF07C1B)
    val Ruby = Color(0xFFE53935)
    val Ink = Color(0xFF0B2240)
    val InkSoft = Color(0xFF39506E)

    /** Sombra de texto para legibilidade por cima do vídeo e do céu. */
    val textShadow = Shadow(Color(0xAA000000), Offset(0f, 2f), 6f)
    val onVideo = TextStyle(color = Color.White, shadow = textShadow)
}

/** Fundo de céu com nuvens suaves e bolhas de luz. */
@Composable
fun AeroSky(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Aero.SkyTop, Aero.Sky, Aero.SkyLight, Color(0xFFDDF7FF))))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            // brilho do sol
            drawCircle(Brush.radialGradient(listOf(Color(0x66FFFFFF), Color.Transparent), Offset(w * 0.85f, h * 0.05f), h * 0.6f), h * 0.6f, Offset(w * 0.85f, h * 0.05f))
            // nuvens
            for ((cx, cy, r) in listOf(Triple(0.18f, 0.22f, 0.16f), Triple(0.27f, 0.2f, 0.12f), Triple(0.7f, 0.32f, 0.14f), Triple(0.8f, 0.3f, 0.1f))) {
                drawCircle(Brush.radialGradient(listOf(Color(0x55FFFFFF), Color.Transparent), Offset(w * cx, h * cy), h * r * 1.6f), h * r * 1.6f, Offset(w * cx, h * cy))
            }
            // bolhas
            for ((cx, cy, r) in listOf(Triple(0.08f, 0.8f, 0.05f), Triple(0.14f, 0.9f, 0.025f), Triple(0.93f, 0.72f, 0.04f), Triple(0.55f, 0.92f, 0.03f), Triple(0.62f, 0.12f, 0.02f))) {
                val c = Offset(w * cx, h * cy); val rr = h * r
                drawCircle(Brush.radialGradient(listOf(Color(0x10FFFFFF), Color(0x55FFFFFF)), c, rr), rr, c)
                drawCircle(Color(0x88FFFFFF), rr * 0.28f, Offset(c.x - rr * 0.35f, c.y - rr * 0.4f))
            }
            // onda verde (grama/aurora) no rodapé
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, h * 0.9f)
                cubicTo(w * 0.3f, h * 0.78f, w * 0.6f, h * 1.0f, w, h * 0.84f)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(p, Brush.verticalGradient(listOf(Color(0x5594E85C), Color(0x9945B52C)), h * 0.78f, h))
        }
        content()
    }
}

/** Painel de vidro claro (sobre o céu). */
fun Modifier.aeroGlass(shape: Shape = RoundedCornerShape(22.dp), dark: Boolean = false): Modifier = this
    .shadow(if (dark) 0.dp else 10.dp, shape, ambientColor = Color(0x330A5FB4), spotColor = Color(0x440A5FB4))
    .clip(shape)
    .background(
        if (dark) Brush.verticalGradient(listOf(Color(0x8C0B2240), Color(0x660B2240)))
        else Brush.verticalGradient(listOf(Color(0xF2FFFFFF), Color(0xD9F2FBFF)))
    )
    .border(1.dp, Brush.verticalGradient(listOf(Color(0xE6FFFFFF), Color(0x55FFFFFF))), shape)
    .glossTop(if (dark) 0.12f else 0.55f)

/** Reflexo brilhante na metade de cima (a "bolha" do Aero). */
fun Modifier.glossTop(alpha: Float = 0.5f): Modifier = drawWithContent {
    drawContent()
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = alpha), Color.White.copy(alpha = 0f)), 0f, size.height * 0.5f),
        topLeft = Offset(size.width * 0.03f, 2f), size = Size(size.width * 0.94f, size.height * 0.48f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height * 0.4f),
    )
}

/** Botão em forma de pílula brilhante. */
@Composable
fun AeroButton(text: String, modifier: Modifier = Modifier, color: Color = Aero.Aqua, dark: Color = Aero.AquaDark, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .shadow(if (enabled) 6.dp else 0.dp, shape, spotColor = dark)
            .clip(shape)
            .background(Brush.verticalGradient(if (enabled) listOf(color.copy(alpha = 0.95f), dark) else listOf(Color(0xFFB8C4CF), Color(0xFF8C99A6))))
            .border(1.dp, Color(0x99FFFFFF), shape)
            .glossTop(0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)); Box(Modifier.size(8.dp)) }
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, style = TextStyle(shadow = Shadow(Color(0x66000000), Offset(0f, 1f), 3f)))
    }
}

/** Botão redondo tipo bolha (tela de voo). */
@Composable
fun AeroBubble(icon: ImageVector, color: Color, desc: String, size: Dp = 64.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .shadow(8.dp, CircleShape, spotColor = color)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(color.copy(alpha = 0.85f), color), center = Offset.Unspecified))
            .border(1.5.dp, Brush.verticalGradient(listOf(Color(0xEEFFFFFF), Color(0x33FFFFFF))), CircleShape)
            .glossTop(0.5f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = Color.White, modifier = Modifier.size(size * 0.46f)) }
}

/** Espaço seguro: afasta o conteúdo do notch e das barras do sistema (o fundo continua em tela cheia). */
@Composable
fun Modifier.safeArea(): Modifier = windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars))

@Composable
fun AeroRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically, content = content)

val AeroPanelPadding = PaddingValues(16.dp)
