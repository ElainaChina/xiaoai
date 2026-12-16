package com.iris.localai.ui.plugins

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iris.localai.I18n
import com.iris.localai.IrisApp
import com.iris.localai.R
import com.iris.localai.agent.plugins.Plugin
import com.iris.localai.ui.components.Divider
import com.iris.localai.ui.components.GroupFootnote
import com.iris.localai.ui.components.ScrollBody
import com.iris.localai.ui.components.SectionTitle
import com.iris.localai.ui.components.SettingsGroup
import com.iris.localai.ui.components.SettingsRow
import com.iris.localai.ui.components.SubpageScaffold
import com.iris.localai.ui.icons.IrisIcons
import com.iris.localai.ui.theme.IrisDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 市场索引地址（仓库里的 index.json，纯静态文件，不需要服务器）。 */
object PluginMarket {
    const val INDEX_URL = "https://raw.githubusercontent.com/ElainaChina/xiaoai-market/main/index.json"

    data class Entry(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val author: String,
        val category: String,
        val manifest: String,
    )

    /** 解析索引；字段缺失的条目跳过（别人的仓库写得不规范时不至于整页报错）。 */
    fun parse(text: String): List<Entry> {
        val o = JSONObject(text)
        val arr = o.optJSONArray("plugins") ?: return emptyList()
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optString("id").trim()
            val manifest = p.optString("manifest").trim()
            if (id.isEmpty() || manifest.isEmpty()) continue
            out += Entry(
                id = id,
                name = p.optString("name").ifBlank { id },
                version = p.optString("version").ifBlank { "1.0.0" },
                description = p.optString("description").trim(),
                author = p.optString("author").trim(),
                category = p.optString("category").trim(),
                manifest = manifest,
            )
        }
        return out
    }

    fun fetch(url: String = INDEX_URL): String {
        val r = com.iris.localai.agent.web.SafeHttpClient().get(
            url,
            mapOf("User-Agent" to "Xiaoai-Market/1.0", "Accept" to "application/json"),
            1024 * 1024,
        )
        if (r.code !in 200..299) throw IllegalStateException("HTTP ${r.code}")
        return String(r.body, Charsets.UTF_8)
    }
}

/**
 * 1.0.2-xiaoai：插件市场。列表来自一个纯静态的 index.json（GitHub 仓库 + raw 链接），
 * 点「获取」= 下载该插件自己的 plugin.json 装进本地；不执行任何下载下来的代码。
 */
@Composable
fun PluginMarketPage(onBack: () -> Unit, onInstalled: (Plugin) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { (ctx.applicationContext as IrisApp).container.agent.plugins }
    val installed by store.plugins.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var list by remember { mutableStateOf<List<PluginMarket.Entry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    fun load() {
        loading = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { PluginMarket.parse(PluginMarket.fetch()) } }
            loading = false
            r.fold(
                onSuccess = { list = it },
                onFailure = { error = it.message ?: I18n.s(R.string.plg_market_fail) },
            )
        }
    }

    LaunchedEffect(Unit) { load() }

    fun install(e: PluginMarket.Entry) {
        busy = e.id
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val text = PluginMarket.fetch(e.manifest)
                    store.install(text, source = "market").getOrThrow()
                }
            }
            busy = null
            r.fold(onSuccess = { onInstalled(it) }, onFailure = { error = it.message ?: I18n.s(R.string.plg_import_failed) })
        }
    }

    SubpageScaffold(I18n.s(R.string.plg_market), onBack) {
        ScrollBody {
            when {
                loading -> SettingsGroup { SettingsRow(I18n.s(R.string.plg_market_loading), icon = IrisIcons.Reload) }
                error != null -> SettingsGroup {
                    SettingsRow(I18n.s(R.string.plg_market_fail), subtitle = error, icon = IrisIcons.Reload, onClick = { load() })
                }
                list.isEmpty() -> SettingsGroup { SettingsRow(I18n.s(R.string.plg_market_empty), icon = IrisIcons.Search) }
                else -> {
                    list.groupBy { it.category.ifBlank { I18n.s(R.string.plg_market_other) } }.forEach { (cat, items) ->
                        SectionTitle(cat)
                        SettingsGroup {
                            items.forEachIndexed { i, e ->
                                if (i > 0) Divider()
                                val has = installed.any { it.id == e.id }
                                SettingsRow(
                                    e.name,
                                    subtitle = e.description.ifBlank { I18n.s(R.string.plg_no_desc) } + " · v" + e.version,
                                    onClick = { if (!has && busy == null) install(e) },
                                    trailing = {
                                        androidx.compose.material3.Text(
                                            if (has) I18n.s(R.string.plg_market_installed)
                                            else if (busy == e.id) I18n.s(R.string.plg_market_getting)
                                            else I18n.s(R.string.plg_market_get),
                                            style = com.iris.localai.ui.theme.IrisType.secondary,
                                            color = if (has) com.iris.localai.ui.theme.Iris.colors.textTertiary
                                            else com.iris.localai.ui.theme.Iris.colors.accent,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    GroupFootnote(I18n.s(R.string.plg_market_footnote))
                }
            }
            Spacer(Modifier.height(IrisDimens.space24))
        }
    }
}
