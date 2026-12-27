package it.frumorn.tratto.ui.impostazioni

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import it.frumorn.tratto.R
import it.frumorn.tratto.backup.BackupCartella
import it.frumorn.tratto.backup.BackupWorker
import it.frumorn.tratto.backup.ImpostazioniBackup
import it.frumorn.tratto.ui.Icona
import it.frumorn.tratto.ui.StatoApp
import it.frumorn.tratto.ui.libreria.quando
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backup automatico in una cartella scelta con il selettore di sistema: nella versione libera
 * prende il posto di Google Drive (stessa firma di quella della versione completa, per questo
 * [stato] e [impostaLavoro] qui non servono). Si ripristina con «Ripristina da file».
 */
@Composable
internal fun SezioneCloud(stato: StatoApp, lavoro: String?, impostaLavoro: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backup by remember { ImpostazioniBackup.stato(context) }.collectAsState()

    fun avviso(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()

    val scegli = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { BackupCartella.scegli(context, uri) } }
                .onSuccess { avviso("已选择备份文件夹") }
                .onFailure { avviso(it.message ?: "无法使用此文件夹") }
        }
    }

    Text("自动备份到文件夹", style = MaterialTheme.typography.titleSmall)
    if (backup.cartella != null) {
        Text("文件夹 · “${backup.nomeCartella ?: "未命名"}”", style = MaterialTheme.typography.bodyMedium)
    }
    val descrizione = when {
        backup.cartella == null ->
            "尚未选择文件夹。可以每天自动保存 .tratto 备份，保留最近 ${BackupCartella.DA_TENERE} 份。" +
                "也可选择 Nextcloud 或 Syncthing 等应用同步的文件夹。需要还原时请选择“从文件恢复”。"
        backup.inCorso -> "正在备份…"
        backup.errore != null -> "上次备份失败 · ${backup.errore}"
        backup.ultimoBackup != null -> "上次备份 · ${quando(backup.ultimoBackup!!)}"
        else -> "暂无备份"
    }
    Text(descrizione, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        if (backup.cartella == null) {
            Button(onClick = { scegli.launch(null) }) {
                Icona(R.drawable.ic_folder_open, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("选择文件夹")
            }
        } else {
            Button(onClick = { BackupWorker.backupOra(context); avviso("已开始备份") }, enabled = !backup.inCorso && lavoro == null) {
                Icona(R.drawable.ic_backup, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("立即备份")
            }
            OutlinedButton(onClick = { scegli.launch(backup.cartella?.let { BackupCartella.documentoCartella(it.toUri()) }) }) {
                Icona(R.drawable.ic_folder_open, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("更改文件夹")
            }
        }
    }
    if (backup.cartella != null) {
        Interruttore("每日自动备份", backup.automatico) { ImpostazioniBackup.impostaAutomatico(context, it) }
        Interruttore("仅在充电时备份", backup.soloInCarica) { ImpostazioniBackup.impostaSoloInCarica(context, it) }
        TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { BackupCartella.scollega(context) }; avviso("已取消关联文件夹") } }) {
            Text("取消关联文件夹", color = MaterialTheme.colorScheme.error)
        }
    }
}
