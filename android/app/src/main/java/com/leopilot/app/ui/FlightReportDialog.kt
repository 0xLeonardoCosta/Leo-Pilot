package com.leopilot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leopilot.app.mission.FlightReport

/** Resumo mostrado ao pousar: o que aconteceu, a que horas, a causa provável e o que fazer. */
@Composable
fun FlightReportDialog(r: FlightReport, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, containerColor = Color(0xFFF4FBFF), shape = RoundedCornerShape(26.dp),
        title = { Text("Resumo do voo", fontWeight = FontWeight.Bold, color = Aero.Ink) },
        text = {
            Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(r.numbers, color = Aero.Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (r.findings.none { it.level != FlightReport.Level.INFO }) Text("Nenhum problema registrado neste voo.", color = Aero.LeafDark, fontWeight = FontWeight.SemiBold)
                r.findings.forEach { f ->
                    val (bg, fg, mark) = when (f.level) {
                        FlightReport.Level.PROBLEM -> Triple(Color(0x1FC92C55), Aero.Ruby, "✖ ")
                        FlightReport.Level.WARNING -> Triple(Color(0x26FF9F1C), Color(0xFF8A3B00), "⚠ ")
                        FlightReport.Level.INFO -> Triple(Color(0x0D0B2240), Aero.Ink, "")
                    }
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(10.dp)) {
                        Text(mark + f.title, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(f.whenText, color = Aero.InkSoft, fontSize = 12.sp)
                        if (f.cause.isNotBlank()) Text(if (f.level == FlightReport.Level.INFO) f.cause else "Causa: ${f.cause}", color = Aero.Ink, fontSize = 13.sp, lineHeight = 17.sp)
                        if (f.action.isNotBlank()) Text("O que fazer: ${f.action}", color = Aero.Ink, fontSize = 13.sp, lineHeight = 17.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}
