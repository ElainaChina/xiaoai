package com.iris.localai.ui.plugins

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iris.localai.I18n
import com.iris.localai.IrisApp
import com.iris.localai.R
import com.iris.localai.agent.plugins.Plugin
import com.iris.localai.ui.agent.McpPage
import com.iris.localai.ui.components.ConfirmDialog
import com.iris.localai.ui.components.Divider
import com.iris.localai.ui.components.GroupFootnote
import com.iris.localai.ui.components.IrisButton
import com.iris.localai.ui.components.IrisSheet
import com.iris.localai.ui.components.ScrollBody
import com.iris.localai.ui.components.SectionTitle
import com.iris.localai.ui.components.SettingsGroup
import com.iris.localai.ui.components.SettingsRow
import com.iris.localai.ui.components.SubpageScaffold
import com.iris.localai.ui.components.SwitchRow
import com.iris.localai.ui.components.irisTextFieldColors
import com.iris.localai.ui.icons.IrisIcons
import com.iris.localai.ui.theme.Iris
import com.iris.localai.ui.theme.IrisDimens
import com.iris.localai.ui.theme.IrisType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1.0.2-xiaoai：工具箱里的「插件」页。
 *
 * 三块内容：
 *  1. 已装的声明式插件（开关 / 查看清单 / 删除）；
 *  2. 添加：插件市场、从文件导入、粘贴 JSON；
 *  3. 进阶：远程 MCP 服务（原来的 MCP 页，改名保留，会写代码的人还能用）。
 */
@Composable
fun PluginsPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { (ctx.applicationContext as IrisApp).container.agent.plugins }
    val plugins by store.plugins.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var importing by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var viewJson by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Plugin?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showMcp by remember { mutableStateOf(false) }
    var showMarket by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { readPluginFile(ctx, uri) } }
            text.fold(
                onSuccess = { body ->
                    store.install(body).fold(
                        onSuccess = { p -> error = null; toast(ctx, I18n.s(R.string.plg_installed, p.name)) },
                        onFailure = { e -> error = e.message ?: I18n.s(R.string.plg_import_failed) },
                    )
                },
                onFailure = { e -> error = e.message ?: I18n.s(R.string.plg_import_failed) },
            )
        }
    }

    if (showMcp) { McpPage(onBack = { showMcp = false }); return }
    if (showMarket) {
        PluginMarketPage(
            onBack = { showMarket = false },
            onInstalled = { p -> showMarket = false; toast(ctx, I18n.s(R.string.plg_installed, p.name)) },
        )
        return
    }

    SubpageScaffold(I18n.s(R.string.plg_title), onBack) {
        ScrollBody {
            SectionTitle(I18n.s(R.string.plg_installed_section))
            if (plugins.isEmpty()) {
                SettingsGroup {
                    SettingsRow(
                        I18n.s(R.string.plg_empty),
                        subtitle = I18n.s(R.string.plg_empty_sub),
                        icon = IrisIcons.Plug,
                    )
                }
            } else {
                SettingsGroup {
                    plugins.forEachIndexed { i, p ->
                        if (i > 0) Divider()
                        SwitchRow(
                            p.name,
                            checked = p.enabled,
                            subtitle = p.description.ifBlank { I18n.s(R.string.plg_no_desc) } + " · " +
                                I18n.s(R.string.plg_action_count, p.actions.size),
                            onChange = { on -> store.setEnabled(p.id, on) },
                        )
                        Divider()
                        SettingsRow(
                            I18n.s(R.string.plg_view),
                            subtitle = I18n.s(R.string.plg_view_sub, p.version, p.id),
                            onClick = { viewJson = p.toJson() },
                        )
                        Divider()
                        SettingsRow(
                            I18n.s(R.string.plg_delete),
                            subtitle = p.name,
                            onClick = { deleting = p },
                            titleColor = Iris.colors.danger,
                        )
                    }
                }
            }
            GroupFootnote(I18n.s(R.string.plg_footnote))

            SectionTitle(I18n.s(R.string.plg_add_section))
            SettingsGroup {
                SettingsRow(
                    I18n.s(R.string.plg_market),
                    subtitle = I18n.s(R.string.plg_market_sub),
                    icon = IrisIcons.Search,
                    onClick = { showMarket = true },
                )
                Divider()
                SettingsRow(
                    I18n.s(R.string.plg_import_file),
                    subtitle = I18n.s(R.string.plg_import_file_sub),
                    icon = IrisIcons.File,
                    onClick = { picker.launch("*/*") },
                )
                Divider()
                SettingsRow(
                    I18n.s(R.string.plg_import_paste),
                    subtitle = I18n.s(R.string.plg_import_paste_sub),
                    icon = IrisIcons.Code,
                    onClick = { pasteText = ""; importing = true },
                )
            }
            error?.let { GroupFootnote("⚠️ $it") }

            SectionTitle(I18n.s(R.string.plg_adv_section))
            SettingsGroup {
                SettingsRow(
                    I18n.s(R.string.plg_mcp),
                    subtitle = I18n.s(R.string.plg_mcp_sub),
                    icon = IrisIcons.Globe,
                    onClick = { showMcp = true },
                )
            }
            Spacer(Modifier.height(IrisDimens.space24))
        }
    }

    if (importing) {
        IrisSheet(onDismiss = { importing = false }) {
            Text(I18n.s(R.string.plg_import_paste), style = IrisType.title)
            Spacer(Modifier.height(IrisDimens.space12))
            OutlinedTextField(
                value = pasteText,
                onValueChange = { pasteText = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 260.dp),
                placeholder = { Text(I18n.s(R.string.plg_paste_hint), style = IrisType.secondary) },
                colors = irisTextFieldColors(),
            )
            Spacer(Modifier.height(IrisDimens.space12))
            IrisButton(I18n.s(R.string.plg_import_do), onClick = {
                store.install(pasteText).fold(
                    onSuccess = { p -> importing = false; error = null; toast(ctx, I18n.s(R.string.plg_installed, p.name)) },
                    onFailure = { e -> error = e.message ?: I18n.s(R.string.plg_import_failed) },
                )
            })
            Spacer(Modifier.height(IrisDimens.space12))
        }
    }

    viewJson?.let { text ->
        IrisSheet(onDismiss = { viewJson = null }) {
            Text(I18n.s(R.string.plg_view), style = IrisType.title)
            Spacer(Modifier.height(IrisDimens.space12))
            Text(text, style = IrisType.monoSmall, modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp))
            Spacer(Modifier.height(IrisDimens.space12))
        }
    }

    deleting?.let { p ->
        ConfirmDialog(
            title = I18n.s(R.string.plg_delete),
            message = I18n.s(R.string.plg_delete_confirm, p.name),
            confirmText = I18n.s(R.string.plg_delete),
            onConfirm = { store.uninstall(p.id) },
            onDismiss = { deleting = null },
        )
    }
}

private fun toast(ctx: Context, text: String) {
    android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_SHORT).show()
}

/** 支持 .json 单文件，或内层含 plugin.json 的 .zip。 */
internal fun readPluginFile(ctx: Context, uri: Uri): String {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IllegalStateException("打不开这个文件")
    if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.substringAfterLast('/').equals("plugin.json", ignoreCase = true)) {
                    return zip.readBytes().toString(Charsets.UTF_8)
                }
                e = zip.nextEntry
            }
        }
        throw IllegalStateException("这个 zip 里没有 plugin.json")
    }
    return bytes.toString(Charsets.UTF_8)
}
