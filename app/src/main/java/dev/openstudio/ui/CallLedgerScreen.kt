package dev.openstudio.ui

import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.openstudio.ledger.CallLedgerDatabase
import dev.openstudio.ledger.CallRecord
import dev.openstudio.ledger.ledgerCsv
import dev.openstudio.ledger.ledgerJson
import java.io.File

@Composable
fun CallLedgerScreen() {
    val context = LocalContext.current
    val rows by CallLedgerDatabase.get(context).calls().observeAll().collectAsState(initial = emptyList())
    var query by remember { mutableStateOf("") }
    val shown = rows.filter { row ->
        query.isBlank() || row.number.contains(query) || (row.displayName ?: "").contains(query, true) || row.transcript.contains(query, true)
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Evidence", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { share(context, "openstudio-ledger.csv", ledgerCsv(shown), "text/csv") }) { Text("Export CSV") }
        Button(onClick = { share(context, "openstudio-ledger.json", ledgerJson(shown), "application/json") }) { Text("Export JSON") }
        if (shown.isEmpty()) {
            Text("No screened calls yet. Receptionist outcomes appear here. Audio is saved only after the caller presses 9 to consent.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, key = { it.id }) { row -> CallRow(row) }
        }
    }
}

@Composable
private fun CallRow(row: CallRecord) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(row.displayName ?: row.number, style = MaterialTheme.typography.titleMedium)
        Text("${row.number}  ${row.stir}  ${row.disposition}  ${row.durationMs / 1000}s")
        Button(onClick = { dev.openstudio.frontdesk.DeskSettings.block(row.number) }, enabled = dev.openstudio.frontdesk.DeskConfig.normalize(row.number) != null) { Text("Block this caller") }
        Text(row.nodePath, style = MaterialTheme.typography.bodySmall)
        Text(row.transcript, style = MaterialTheme.typography.bodySmall)
        Text(row.sha256, style = MaterialTheme.typography.bodySmall)
        Button(onClick = { play(row.wavPath) }, enabled = row.wavPath.isNotBlank() && File(row.wavPath).isFile) { Text("Play recording") }
        Button(onClick = {
            val file = File(row.wavPath)
            if (row.wavPath.isBlank() || !file.isFile) return@Button
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "Recording"))
        }) { Text("Share audio") }
    }
}

private fun play(path: String) {
    val file = File(path)
    if (!file.exists()) return
    val player = MediaPlayer()
    player.setDataSource(file.absolutePath)
    player.setOnCompletionListener { it.release() }
    player.prepare()
    player.start()
}

private fun share(context: android.content.Context, name: String, body: String, type: String) {
    val dir = File(context.cacheDir, "export").apply { mkdirs() }
    val file = File(dir, name)
    file.writeText(body)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, name))
}
