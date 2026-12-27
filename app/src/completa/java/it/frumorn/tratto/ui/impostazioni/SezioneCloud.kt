package it.frumorn.tratto.ui.impostazioni

import android.widget.Toast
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
import it.frumorn.tratto.R
import it.frumorn.tratto.backup.BackupWorker
import it.frumorn.tratto.backup.DriveBackup
import it.frumorn.tratto.backup.ImpostazioniBackup
import it.frumorn.tratto.backup.rememberAccessoDrive
import it.frumorn.tratto.ui.Icona
import it.frumorn.tratto.ui.StatoApp
import it.frumorn.tratto.ui.libreria.quando
import kotlinx.coroutines.launch

/**
 * Backup su Google Drive, sotto il backup su file di [SezioneBackup]. Solo nella versione
 * completa: quella libera qui ha il backup automatico in una cartella. [lavoro] e' il messaggio
 * dell'operazione in corso, condiviso con il backup su file.
 */
@Composable
internal fun SezioneCloud(stato: StatoApp, lavoro: String?, impostaLavoro: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drive by remember { ImpostazioniBackup.stato(context) }.collectAsState()

    fun avviso(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()

    val collega = rememberAccessoDrive { r -> r.onSuccess { avviso("已连接 Google 云端硬盘") }.onFailure { avviso(it.message ?: "连接失败") } }

    Text("Google Drive", style = MaterialTheme.typography.titleSmall)
    val descrizione = when {
        drive.account == null -> "尚未连接。本应用仅访问自己在云端硬盘 Tratto 文件夹中创建的文件。"
        drive.inCorso -> "正在备份…"
        drive.serveAccesso -> "请轻点“连接”重新登录。"
        drive.errore != null -> "上次尝试失败 · ${drive.errore}"
        drive.ultimoBackup != null -> "已连接 ${drive.account}。上次备份 · ${quando(drive.ultimoBackup!!)}"
        else -> "已连接 ${drive.account}。暂无备份。"
    }
    Text(descrizione, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        if (drive.account == null || drive.serveAccesso) {
            Button(onClick = collega) {
                Icona(R.drawable.ic_cloud_upload, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("连接 Google 云端硬盘")
            }
        } else {
            Button(onClick = { BackupWorker.backupOra(context); avviso("已开始云端备份") }, enabled = !drive.inCorso) {
                Icona(R.drawable.ic_cloud_upload, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("立即备份")
            }
            OutlinedButton(onClick = {
                scope.launch {
                    impostaLavoro("正在从云端下载笔记…")
                    runCatching { DriveBackup(context).ripristinaDaDrive(stato.archivio) }
                        .onSuccess { avviso("已从云端恢复笔记"); stato.versioneAnteprime++ }
                        .onFailure { avviso(it.message ?: "恢复失败") }
                    impostaLavoro(null)
                }
            }, enabled = !drive.inCorso && lavoro == null) { Text("从云端恢复") }
        }
    }
    if (drive.account != null) {
        Interruttore("每日自动备份", drive.automatico) { ImpostazioniBackup.impostaAutomatico(context, it) }
        Interruttore("仅通过 Wi-Fi", drive.soloWifi) { ImpostazioniBackup.impostaSoloWifi(context, it) }
        Interruttore("仅在充电时备份", drive.soloInCarica) { ImpostazioniBackup.impostaSoloInCarica(context, it) }
        TextButton(onClick = { scope.launch { runCatching { DriveBackup(context).disconnetti() }; avviso("已断开 Google 云端硬盘") } }) {
            Text("断开 Google 云端硬盘", color = MaterialTheme.colorScheme.error)
        }
    }
}
