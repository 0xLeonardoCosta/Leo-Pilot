package com.leopilot.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Mostra a falha da última execução, para copiar ou compartilhar com o desenvolvedor. */
@Composable
fun CrashDialog(text: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("O app fechou sozinho da última vez") },
        text = {
            Column {
                Text("Copie ou compartilhe o texto abaixo e mande para o desenvolvedor. É isso que mostra a causa exata.", fontSize = 13.sp)
                SelectionContainer {
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Leo Pilot - erro", text))
                Toast.makeText(ctx, "Erro copiado", Toast.LENGTH_SHORT).show()
            }) { Text("COPIAR") }
        },
        dismissButton = {
            Column {
                TextButton(onClick = {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Leo Pilot - erro"); putExtra(Intent.EXTRA_TEXT, text)
                    }, "Enviar erro"))
                }) { Text("COMPARTILHAR") }
                TextButton(onClick = onClose) { Text("FECHAR") }
            }
        },
    )
}
