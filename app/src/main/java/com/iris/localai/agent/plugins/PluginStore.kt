package com.iris.localai.agent.plugins

import android.content.Context
import com.iris.localai.R
import com.iris.localai.agent.core.Permission
import com.iris.localai.agent.tools.AgentTool
import com.iris.localai.agent.tools.ToolEnv
import com.iris.localai.agent.tools.ToolGroup
import com.iris.localai.agent.tools.ToolResult
import com.iris.localai.agent.tools.ToolRisk
import com.iris.localai.agent.tools.capTokens
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.iris.localai.util.HintLog
import com.iris.localai.I18n
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * 已安装的声明式插件（`filesDir/plugins/<id>/plugin.json`）。
 *
 * 插件包 = 一个目录 + 一份 plugin.json，所以「外置」很彻底：
 * 装机自带 0 个，用户从插件市场下载或本地导入，删掉就是删目录。
 * 启用状态记在 SharedPreferences（不改用户的 plugin.json，升级插件不丢开关）。
 */
class PluginStore(context: Context) {
    private val ctx = context.applicationContext ?: context
    private val root = File(ctx.filesDir, "plugins")
    private val prefs = ctx.getSharedPreferences("xiaoai_plugins", Context.MODE_PRIVATE)

    private val _plugins = MutableStateFlow<List<Plugin>>(emptyList())
    val plugins: StateFlow<List<Plugin>> = _plugins.asStateFlow()

    init { reload() }

    private fun enabledOf(id: String, dflt: Boolean = true) = prefs.getBoolean("on_$id", dflt)
    private fun alwaysOf(id: String) = prefs.getBoolean("always_$id", false)

    fun reload() {
        val list = ArrayList<Plugin>()
        runCatching {
            root.listFiles()?.sortedBy { it.name }?.forEach { dir ->
                val f = File(dir, "plugin.json")
                if (f.isFile) {
                    Plugin.parse(f.readText(), source = if (File(dir, ".market").exists()) "market" else "local")
                        .getOrNull()?.let { p -> list += p.copy(enabled = enabledOf(p.id)) }
                }
            }
        }
        _plugins.value = list
    }

    fun get(id: String): Plugin? = _plugins.value.firstOrNull { it.id == id }

    fun setEnabled(id: String, on: Boolean) {
        prefs.edit().putBoolean("on_$id", on).apply()
        _plugins.value = _plugins.value.map { if (it.id == id) it.copy(enabled = on) else it }
    }

    /** 本次进程内已授权的插件（MCP 同款语义：问一次，本次运行不再问）。 */
    private val session = java.util.Collections.synchronizedSet(HashSet<String>())

    fun isAllowed(id: String): Boolean = alwaysOf(id) || id in session
    fun allowForSession(id: String) { session.add(id) }
    fun allowAlways(id: String) { prefs.edit().putBoolean("always_$id", true).apply(); session.add(id) }

    /** 安装（同 id 覆盖升级，保留启用状态）。 */
    fun install(text: String, source: String = "local"): Result<Plugin> = runCatching {
        val p = Plugin.parse(text, source).getOrThrow()
        val dir = File(root, p.id)
        dir.mkdirs()
        File(dir, "plugin.json").writeText(p.toJson())
        File(dir, ".market").takeIf { source == "market" }?.writeText("")
        reload()
        get(p.id) ?: p
    }.onFailure { HintLog.add("插件安装失败：" + (it.message ?: ""), HintLog.Source.TOOL) }

    fun uninstall(id: String) {
        runCatching { File(root, id).deleteRecursively() }
        prefs.edit().remove("on_$id").remove("always_$id").apply()
        reload()
    }

    /** 交给智能体的工具（只算已启用的插件）。 */
    fun tools(): List<AgentTool> = _plugins.value.filter { it.enabled }.flatMap { p ->
        p.actions.map { a -> PluginTool(toolName(p, a), p, a, this) }
    }

    companion object {
        fun toolName(p: Plugin, a: PluginAction) = "plugin_${p.id}_${a.name}".replace('-', '_')
    }
}

/**
 * 一个声明式动作 = 一个工具。执行方式：拼 URL → 带插件 header → SafeHttpClient GET → 截断返回。
 * 只支持 GET（声明式插件面向「查数据」，不做写操作，减少被提示词注入利用的面）。
 */
class PluginTool(
    override val name: String,
    val plugin: Plugin,
    val action: PluginAction,
    private val store: PluginStore,
) : AgentTool {
    override val label = "${plugin.name} · ${action.label}"
    override val description = action.description.ifBlank { plugin.description }
    override val promptLine: String = buildString {
        append(name).append('(')
        append(action.params.joinToString(", ") { p -> p.name + if (p.required) "" else "?" })
        append("): ").append(description.take(120))
    }
    override val risk = ToolRisk.NETWORK
    override val group = ToolGroup.PLUGIN

    override fun permissionFor(args: JsonObject, base: Permission, env: ToolEnv): Permission =
        if (store.isAllowed(plugin.id)) Permission.ALLOW else Permission.ASK

    override fun run(args: JsonObject, env: ToolEnv): ToolResult {
        store.allowForSession(plugin.id)
        val url = runCatching {
            PluginRunner.buildUrl(plugin, action, args)
        }.getOrElse { e ->
            return ToolResult(false, "Error: ${e.message}", "参数不对")
        }
        val r = runCatching { PluginRunner.get(url, plugin.headers) }
        return r.fold(
            onSuccess = { body ->
                val text = body.ifBlank { "(空结果)" }
                val capped = capTokens(text, env.outputTokens)
                ToolResult(true, capped, I18n.s(R.string.plugin_ok, plugin.name, text.length))
            },
            onFailure = { e ->
                val msg = e.message ?: e.javaClass.simpleName
                HintLog.add(I18n.s(R.string.plugin_fail, plugin.name, action.label, msg), HintLog.Source.TOOL)
                ToolResult(false, "Error: ${plugin.name}: $msg", msg.take(40))
            },
        )
    }
}

/** 纯逻辑 + 一次 GET，拆开便于单测（拼 URL 不碰网络）。 */
object PluginRunner {
    private val PH = Regex("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}")

    /** 把 `{{arg}}` 换成实参（URL 编码）；缺必填参数直接抛错。 */
    fun buildUrl(plugin: Plugin, action: PluginAction, args: JsonObject): String {
        val values = LinkedHashMap<String, String>()
        action.params.forEach { p ->
            val v = str(args[p.name])?.takeIf { it.isNotBlank() }
            if (v == null && p.required) throw IllegalArgumentException("缺少参数 ${p.name}")
            if (v != null) values[p.name] = v
        }
        var path = action.path
        // 未声明的占位符也允许（宽容）：取同名字段
        PH.findAll(path).map { it.groupValues[1] }.toSet().forEach { k ->
            if (k !in values) str(args[k])?.takeIf { it.isNotBlank() }?.let { values[k] = it }
        }
        path = PH.replace(path) { m -> values[m.groupValues[1]]?.let { enc(it) } ?: "" }
        val base = plugin.baseUrl.trimEnd('/')
        val full = if (path.startsWith("http://") || path.startsWith("https://")) path
        else base + (if (path.startsWith("/")) path else "/$path")
        val guard = com.iris.localai.agent.web.NetGuard
        if (guard.obviouslyLocal(full)) throw IllegalStateException(guard.REFUSED)
        return full
    }

    fun get(url: String, headers: Map<String, String>): String {
        val h = LinkedHashMap<String, String>()
        h["User-Agent"] = "Xiaoai-Plugin/1.0"
        h["Accept"] = "application/json, text/plain, */*"
        h.putAll(headers)
        val r = com.iris.localai.agent.web.SafeHttpClient().get(url, h, MAX_BYTES)
        val text = String(r.body, Charsets.UTF_8)
        if (r.code !in 200..299) throw IllegalStateException("HTTP ${r.code} " + text.take(200))
        return text
    }

    // 单次返回上限 512 KB（超出截断，交给 capTokens 再按 token 收）
    private const val MAX_BYTES = 512 * 1024

    /** JSON 元素取字符串（数字/布尔也转成文本；对象数组按 JSON 文本给）。 */
    private fun str(el: JsonElement?): String? = when (el) {
        null -> null
        is JsonPrimitive -> el.content
        else -> el.toString()
    }

    /** 参数名里允许中文，但 URL 里要编码。 */
    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
