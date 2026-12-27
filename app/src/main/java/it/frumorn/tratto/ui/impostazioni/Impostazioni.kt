package it.frumorn.tratto.ui.impostazioni

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.frumorn.tratto.R
import it.frumorn.tratto.data.DoppioClic
import it.frumorn.tratto.data.Sfondo
import it.frumorn.tratto.scrittura.Trascrittore
import it.frumorn.tratto.ui.BottoneIcona
import it.frumorn.tratto.ui.Schermata
import it.frumorn.tratto.ui.StatoApp
import it.frumorn.tratto.ui.theme.Eyebrow
import it.frumorn.tratto.ui.theme.Tema

@Composable
fun Impostazioni(stato: StatoApp) {
    val p = stato.preferenze
    BackHandler { stato.schermata = Schermata.Libreria }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BottoneIcona(R.drawable.ic_arrow_back, "返回笔记库") { stato.schermata = Schermata.Libreria }
            Spacer(Modifier.width(8.dp))
            Column {
                Text("trattoonwan", style = Eyebrow, color = MaterialTheme.colorScheme.primary)
                Text("设置", style = MaterialTheme.typography.headlineLarge)
            }
        }
        Column(Modifier.widthIn(max = 640.dp).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Sezione("签字笔")
            Voce("压感灵敏度", "调整书写力度对笔画粗细的影响") {
                Scelta(listOf(0.6f to "轻", 1f to "中", 1.5f to "重"), p.sensibilita) { stato.impostaSensibilita(it) }
            }
            Voce("双击笔身按键", "在应用内将笔靠近屏幕时生效") {
                Scelta(listOf(DoppioClic.NUOVA_NOTA to "新建笔记", DoppioClic.GOMMA to "橡皮擦", DoppioClic.NIENTE to "无操作"), p.doppioClic) { p.impostaDoppioClic(it) }
            }
            // Tutte e due servono solo con il riconoscimento della scrittura, che la versione libera non ha.
            if (Trascrittore.DISPONIBILE) {
                Voce("手写美化", "将识别出的文字重新转为手写体时使用的样式") {
                    Scelta(listOf(it.frumorn.tratto.scrittura.Stile.CORSIVO to "连笔体", it.frumorn.tratto.scrittura.Stile.STAMPATELLO to "印刷体"), p.stileBellaScrittura) { p.impostaStileBellaScrittura(it) }
                }
                VoceInterruttore("自动计算", "写下算式和等号后，结果会显示在旁边。首次使用手写识别时需下载约 14 MB 的模型。", p.calcoliAutomatici) { p.impostaCalcoliAutomatici(it) }
            }
            VoceInterruttore("允许手指书写", "关闭后，手指仅用于滚动和缩放", p.disegnaConDita) { p.impostaDita(it) }
            VoceInterruttore(
                "书写时锁定亮度",
                "使用自动亮度时，避免手遮挡传感器导致亮度变化",
                p.luceStabile,
            ) { p.impostaLuceStabile(it) }

            Sezione("速记")
            SezioneNotaRapida()

            Sezione("页面")
            Voce("新笔记默认纸张", null) {
                Scelta(listOf(Sfondo.BIANCO to "空白", Sfondo.RIGHE to "横线", Sfondo.QUADRETTI to "方格", Sfondo.PUNTINI to "点阵"), p.sfondoPredefinito) { p.impostaSfondo(it) }
            }

            Sezione("外观")
            Voce("主题", null) {
                Scelta(listOf(Tema.SISTEMA to "跟随系统", Tema.CHIARO to "浅色", Tema.SCURO to "深色"), p.tema) { p.impostaTema(it) }
            }
            VoceInterruttore("直角界面", "使用直角边框", p.spigoloVivo) { p.impostaSpigolo(it) }

            Sezione("备份")
            SezioneBackup(stato)

            Sezione("快捷方式")
            Text(
                "在应用外也能新建笔记。\n" +
                    "• 在快捷设置中添加“新建笔记”磁贴。\n" +
                    "• 长按应用图标，将“新建笔记”拖到桌面。\n" +
                    "• 通过无障碍按钮，在其他应用上方打开速记。\n" +
                    "• Lawnchair 用户可在桌面设置 › 手势 › 双击 › 应用中选择 trattoonwan 的“新建笔记”。",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun Sezione(nome: String) {
    Spacer(Modifier.height(20.dp))
    Text(nome.uppercase(), style = Eyebrow, color = MaterialTheme.colorScheme.primary)
    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun Voce(titolo: String, sottotitolo: String?, controllo: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(titolo, style = MaterialTheme.typography.titleSmall)
        if (sottotitolo != null) Text(sottotitolo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        controllo()
    }
}

@Composable
private fun VoceInterruttore(titolo: String, sottotitolo: String, valore: Boolean, onCambio: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(titolo, style = MaterialTheme.typography.titleSmall)
            Text(sottotitolo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(valore, onCambio)
    }
}

@Composable
private fun <T> Scelta(opzioni: List<Pair<T, String>>, corrente: T, onScelta: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        opzioni.forEachIndexed { i, (v, nome) ->
            SegmentedButton(selected = v == corrente, onClick = { onScelta(v) }, shape = SegmentedButtonDefaults.itemShape(i, opzioni.size)) { Text(nome) }
        }
    }
}
