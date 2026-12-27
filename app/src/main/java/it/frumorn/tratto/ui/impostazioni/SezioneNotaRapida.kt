package it.frumorn.tratto.ui.impostazioni

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import it.frumorn.tratto.R
import it.frumorn.tratto.ingressi.ServizioNotaRapida
import it.frumorn.tratto.notarapida.NotaRapidaActivity
import it.frumorn.tratto.ui.Icona
import it.frumorn.tratto.ui.theme.LocalTrattoColors

/** Nota rapida: cos'e', se la scorciatoia di sistema e' attiva, dove attivarla e un modo per provarla. */
@Composable
fun SezioneNotaRapida() {
    val context = LocalContext.current
    var attivo by remember { mutableStateOf(ServizioNotaRapida.attivo(context)) }
    // Si aggiorna da solo quando si torna dalle impostazioni di sistema.
    DisposableEffect(context) {
        val am = context.getSystemService(AccessibilityManager::class.java)
        val ascolto = AccessibilityManager.AccessibilityServicesStateChangeListener { attivo = ServizioNotaRapida.attivo(context) }
        am?.addAccessibilityServicesStateChangeListener(context.mainExecutor, ascolto)
        onDispose { am?.removeAccessibilityServicesStateChangeListener(ascolto) }
    }

    Text(
        "在任意应用上方打开便签，书写内容会自动保存到笔记库。直接关闭空白便签不会创建笔记。",
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val colore = if (attivo) LocalTrattoColors.current.success else MaterialTheme.colorScheme.outline
        Box(Modifier.size(10.dp).clip(CircleShape).background(colore))
        Spacer(Modifier.width(10.dp))
        Text(
            if (attivo) "已启用，可使用无障碍按钮或音量键打开" else "跨应用速记尚未启用",
            style = MaterialTheme.typography.titleSmall,
        )
    }
    Text(
        "下拉快捷设置，轻点编辑图标，添加“速记”磁贴。" +
            "也可以在无障碍设置中启用“${context.getString(R.string.servizio_nota_rapida)}”及快捷方式。" +
            "轻点悬浮的无障碍按钮或同时长按两个音量键即可打开。此服务不会读取屏幕。\n" +
            "双击笔身按键仅在本应用内生效，其他应用中由 Android 处理。" +
            "在后台监听按键会干扰正常书写。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        Button(onClick = { apriAccessibilita(context) }) {
            Icona(R.drawable.ic_settings, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("打开无障碍设置")
        }
        OutlinedButton(onClick = { NotaRapidaActivity.apri(context) }) {
            Icona(R.drawable.ic_edit_note, null, dimensione = 18.dp); Spacer(Modifier.width(8.dp)); Text("试用速记")
        }
    }
}

/**
 * La pagina del servizio, se il sistema la apre anche alle app (Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS
 * non e' pubblica e di solito chiede un permesso di sistema); altrimenti l'elenco di Accessibilita'
 * con la voce di Tratto evidenziata.
 */
private fun apriAccessibilita(context: Context) {
    val nome = ServizioNotaRapida.componente(context).flattenToString()
    val dettaglio = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
        .putExtra(Intent.EXTRA_COMPONENT_NAME, nome)
    val elenco = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .putExtra(":settings:fragment_args_key", nome)
        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", nome) })
    runCatching { context.startActivity(dettaglio) }
        .recoverCatching { context.startActivity(elenco) }
}
