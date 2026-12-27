package it.frumorn.tratto.ui.impostazioni

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import it.frumorn.tratto.R
import it.frumorn.tratto.backup.BackupLocale
import it.frumorn.tratto.backup.ModoRipristino
import it.frumorn.tratto.ui.Icona
import it.frumorn.tratto.ui.StatoApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backup su file e backup automatico: su Google Drive nella versione completa, in una cartella
 * nella libera ([SezioneCloud], diversa nei due flavor).
 */
@Composable
fun SezioneBackup(stato: StatoApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var daRipristinare by remember { mutableStateOf<android.net.Uri?>(null) }
    var lavoro by remember { mutableStateOf<String?>(null) }

    fun avviso(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()

    val esporta = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupLocale.MIME)) { uri ->
        if (uri != null) scope.launch {
            lavoro = "正在保存备份…"
            runCatching {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { BackupLocale.esporta(stato.archivio, it) } }
            }.onSuccess { avviso("已备份 ${stato.archivio.note.value.size} 条笔记") }
                .onFailure { avviso("备份失败 · ${it.message}") }
            lavoro = null
        }
    }
    val apri = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> daRipristinare = uri }

    Text("将全部笔记保存到一个 .tratto 文件，可存放在电脑或网盘中。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        Button(onClick = { esporta.launch(BackupLocale.nomeFile()) }, enabled = lavoro == null) {
            Icona(R.drawable.ic_backup, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("导出备份")
        }
        OutlinedButton(onClick = { apri.launch(arrayOf("*/*")) }, enabled = lavoro == null) {
            Icona(R.drawable.ic_history, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("从文件恢复")
        }
    }
    lavoro?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

    Spacer(Modifier.height(12.dp))
    SezioneCloud(stato, lavoro) { lavoro = it }

    daRipristinare?.let { uri ->
        AlertDialog(
            onDismissRequest = { daRipristinare = null },
            title = { Text("恢复备份？") },
            text = {
                Text("“合并”会添加备份中的笔记。遇到同一笔记的不同版本时保留较新版本，另一份存为副本。\n\n“替换”会删除当前所有笔记，再恢复备份。")
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    listOf(ModoRipristino.UNISCI to "合并", ModoRipristino.SOSTITUISCI to "替换").forEach { (modo, nome) ->
                        TextButton(onClick = {
                            daRipristinare = null
                            scope.launch {
                                lavoro = "正在恢复…"
                                runCatching {
                                    withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { BackupLocale.ripristina(stato.archivio, it, modo) } }
                                }.onSuccess { r ->
                                    avviso("恢复完成，已新增 ${r.aggiunte} 条，更新 ${r.aggiornate} 条" + if (r.copie > 0) "，另存 ${r.copie} 份副本" else "")
                                    stato.versioneAnteprime++
                                }.onFailure { avviso(it.message ?: "恢复失败") }
                                lavoro = null
                            }
                        }) { Text(nome, color = if (modo == ModoRipristino.SOSTITUISCI) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                    }
                }
            },
            dismissButton = { TextButton({ daRipristinare = null }) { Text("撤销") } },
        )
    }
}

/** Anche per [SezioneCloud] dei due flavor. */
@Composable
internal fun Interruttore(testo: String, valore: Boolean, onCambio: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(testo, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(valore, onCambio)
    }
}
