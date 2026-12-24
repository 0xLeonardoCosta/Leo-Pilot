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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.lerp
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
    /** Modo escuro ligado agora. Todas as cores abaixo dependem dele e a tela se redesenha sozinha. */
    var dark by mutableStateOf(false)
    private fun c(light: Long, night: Long) = Color(if (dark) night else light)

    val SkyTop get() = c(0xFF0A5FB4, 0xFF04070C)
    val Sky get() = c(0xFF2EA8E8, 0xFF08111C)
    val SkyLight get() = c(0xFF9EE3FF, 0xFF0D1C2B)
    val SkyLow get() = c(0xFFDDF7FF, 0xFF102433)
    // À noite, estas cores servem para texto e luzes de status: mais claras que o fundo, sem brilho forte
    val Aqua get() = c(0xFF00B4E6, 0xFF4FA9C9)
    val AquaDark get() = c(0xFF0077B8, 0xFF7DBBD6)
    val Leaf get() = c(0xFF5CCB3C, 0xFF7DBB6B)
    val LeafDark get() = c(0xFF2E9A1E, 0xFF86C077)
    val Sun get() = c(0xFFFFB02E, 0xFFD9A24A)
    val Ember get() = c(0xFFF07C1B, 0xFFDB9A5E)
    val Ruby get() = c(0xFFE53935, 0xFFE28A85)
    val Ink get() = c(0xFF0B2240, 0xFFC6D0DB)
    val InkSoft get() = c(0xFF39506E, 0xFF92A2B3)
    val WarnInk get() = c(0xFF8A3B00, 0xFFDDB083)
    /** Fundo de diálogos e painéis lisos. */
    val Surface get() = c(0xFFF4FBFF, 0xFF121A24)
    /** Bloco levemente destacado dentro de um painel. */
    val Tint get() = c(0x0D0B2240, 0x1486A8C8)
    /** Texto e ícones sobre vídeo, botões e céu: branco de dia, cinza-claro à noite. */
    val OnDark get() = c(0xFFFFFFFF, 0xFFCDD6DF)
    val OnDarkSoft get() = c(0xFFCFE9FF, 0xFF9FB4C6)
    val StatTop get() = c(0xFFFFE2BF, 0xFF33271A)
    val StatBottom get() = c(0xFFFFC98A, 0xFF281E13)
    val StatInk get() = c(0xFF8A4A12, 0xFFD6AC80)

    /** Botões e ícones coloridos: à noite, a mesma cor bem mais escura. */
    fun fill(color: Color) = if (dark) lerp(color, Color(0xFF0A1016), 0.55f) else color
    fun edge(alpha: Float) = Color.White.copy(alpha = if (dark) alpha * 0.22f else alpha)

    /** Sombra de texto para legibilidade por cima do vídeo e do céu. */
    val textShadow = Shadow(Color(0xAA000000), Offset(0f, 2f), 6f)
    val onVideo get() = TextStyle(color = OnDark, shadow = textShadow)
}

/** Fundo de céu com nuvens suaves e bolhas de luz. */
@Composable
fun AeroSky(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Aero.SkyTop, Aero.Sky, Aero.SkyLight, Aero.SkyLow)))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            if (Aero.dark) {
                // noite: aurora discreta e poucas estrelas fracas, sem nada piscando
                drawRect(Brush.radialGradient(listOf(Color(0x1F2E8C8C), Color.Transparent), Offset(w * 0.7f, h * 0.15f), w * 0.5f))
                for (i in 0 until 26) drawCircle(Color(0x50AFC3D6), 1.2f + i % 3 * 0.5f, Offset(w * ((i * 0.381f + 0.07f) % 1f), h * 0.6f * ((i * 0.217f + 0.05f) % 1f)))
            } else {
            // brilho do sol
            drawCircle(Brush.radialGradient(listOf(Color(0x66FFFFFF), Color.Transparent), Offset(w * 0.85f, h * 0.05f), h * 0.6f), h * 0.6f, Offset(w * 0.85f, h * 0.05f))
            // nuvens
            for ((cx, cy, r) in listOf(Triple(0.18f, 0.22f, 0.16f), Triple(0.27f, 0.2f, 0.12f), Triple(0.7f, 0.32f, 0.14f), Triple(0.8f, 0.3f, 0.1f))) {
                drawCircle(Brush.radialGradient(listOf(Color(0x55FFFFFF), Color.Transparent), Offset(w * cx, h * cy), h * r * 1.6f), h * r * 1.6f, Offset(w * cx, h * cy))
            }
            }
            // onda verde (grama/aurora) no rodapé
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, h * 0.9f)
                cubicTo(w * 0.3f, h * 0.78f, w * 0.6f, h * 1.0f, w, h * 0.84f)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(p, Brush.verticalGradient(if (Aero.dark) listOf(Color(0x33143020), Color(0x660C1F14)) else listOf(Color(0x5594E85C), Color(0x9945B52C)), h * 0.78f, h))
        }
        content()
    }
}

/** Painel de vidro claro (sobre o céu). */
fun Modifier.aeroGlass(shape: Shape = RoundedCornerShape(22.dp), dark: Boolean = false): Modifier = this
    .shadow(if (dark) 0.dp else 10.dp, shape, ambientColor = Color(0x330A5FB4), spotColor = Color(0x440A5FB4))
    .clip(shape)
    .background(
        if (dark) Brush.verticalGradient(if (Aero.dark) listOf(Color(0xB3060B12), Color(0x99060B12)) else listOf(Color(0x8C0B2240), Color(0x660B2240)))
        else if (Aero.dark) Brush.verticalGradient(listOf(Color(0xF2182330), Color(0xEB0F1822)))
        else Brush.verticalGradient(listOf(Color(0xF2FFFFFF), Color(0xD9F2FBFF)))
    )
    .border(1.dp, Brush.verticalGradient(listOf(Aero.edge(0.9f), Aero.edge(0.33f))), shape)

/** Reflexo brilhante na metade de cima (a "bolha" do Aero). */
fun Modifier.glossTop(alpha: Float = 0.5f): Modifier = drawWithContent {
    drawContent()
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = if (Aero.dark) alpha * 0.18f else alpha), Color.White.copy(alpha = 0f)), 0f, size.height * 0.5f),
        topLeft = Offset(size.width * 0.03f, 2f), size = Size(size.width * 0.94f, size.height * 0.48f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height * 0.4f),
    )
}

/** Botão em forma de pílula brilhante. */
@Composable
fun AeroButton(text: String, modifier: Modifier = Modifier, color: Color = Color(0xFF00B4E6), dark: Color = Color(0xFF0077B8), enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .shadow(if (enabled) 6.dp else 0.dp, shape, spotColor = dark)
            .clip(shape)
            .background(Brush.verticalGradient(if (enabled) listOf(Aero.fill(color).copy(alpha = 0.95f), Aero.fill(dark)) else listOf(Aero.fill(Color(0xFFB8C4CF)), Aero.fill(Color(0xFF8C99A6)))))
            .border(1.dp, Aero.edge(0.6f), shape)
            .glossTop(0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, tint = Aero.OnDark, modifier = Modifier.size(20.dp)); Box(Modifier.size(8.dp)) }
        Text(text, color = Aero.OnDark, fontWeight = FontWeight.Bold, fontSize = 15.sp, style = TextStyle(shadow = Shadow(Color(0x66000000), Offset(0f, 1f), 3f)))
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
            .background(Brush.radialGradient(listOf(Aero.fill(color).copy(alpha = 0.85f), Aero.fill(color)), center = Offset.Unspecified))
            .border(1.5.dp, Brush.verticalGradient(listOf(Aero.edge(0.93f), Aero.edge(0.2f))), CircleShape)
            .glossTop(0.5f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = Aero.OnDark, modifier = Modifier.size(size * 0.46f)) }
}

/** Espaço seguro: afasta o conteúdo do notch e das barras do sistema (o fundo continua em tela cheia). */
@Composable
fun Modifier.safeArea(): Modifier = windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars))

@Composable
fun AeroRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically, content = content)

val AeroPanelPadding = PaddingValues(16.dp)
