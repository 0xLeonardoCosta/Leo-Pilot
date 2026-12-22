package com.leopilot.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/** Primeira abertura: o piloto lê e aceita as responsabilidades antes de usar. */
@Composable
fun TermsDialog(onAccept: () -> Unit, onExit: () -> Unit) {
    val ctx = LocalContext.current
    fun open(page: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PLANNER_URL + page))) } }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Antes de voar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Você é o piloto responsável pelo voo e deve cumprir as regras do local (no Brasil: ANAC, DECEA e ANATEL).\n\n" +
                    "O modelo de terreno não tem prédios, torres, fios nem árvores isoladas. Confira o local, mantenha o drone à vista e esteja pronto para assumir o controle.\n\n" +
                    "O Leo Pilot é gratuito e está em fase beta. Seus voos ficam neste celular e, se você entrar, no seu Google Drive.")
                Row {
                    TextButton(onClick = { open("termos.html") }) { Text("Termos de uso") }
                    TextButton(onClick = { open("privacidade.html") }) { Text("Privacidade") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text("Li e aceito") } },
        dismissButton = { TextButton(onClick = onExit) { Text("Sair") } },
    )
}
