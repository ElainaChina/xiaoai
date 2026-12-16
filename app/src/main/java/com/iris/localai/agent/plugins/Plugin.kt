package com.iris.localai.agent.plugins

import org.json.JSONObject

/**
 * 小艾的「声明式 HTTP 插件」（1.0.2-xiaoai 第 2 包）。
 *
 * 和上游 MCP 的区别：MCP 需要一台服务器、跑一个会执行代码的进程，手机上很难自带；
 * 声明式插件是**一段 JSON（plugin.json）**，只描述「调哪个网址、带哪些参数」，
 * 由小艾自己去发这个 GET 请求，然后把返回内容交给模型。所以：
 *  - 不执行任何第三方代码（没有脚本引擎，天然安全）；
 *  - 一个插件几 KB，随装随用、可整套外置（跟宠物包一样走插件市场下载）；
 *  - 走 [com.iris.localai.agent.web.SafeHttpClient]，本机 / 局域网地址照样被 NetGuard 拦掉。
 *
 * 清单格式（`plugin.json`）：
 * ```
 * {
 *   "schema": 1,
 *   "id": "weather",                        // 小写字母数字 _ -，必填
 *   "name": "天气",                          // 显示名
 *   "version": "1.0.0",
 *   "description": "查询城市天气",
 *   "author": "…", "homepage": "…",
 *   "baseUrl": "https://api.example.com",   // 必填，只允许 http/https
 *   "headers": { "X-Api-Key": "…" },        // 可选，随每个请求带上
 *   "actions": [                            // 必填，一条 = 一个工具
 *     {
 *       "name": "forecast",                 // 工具名后缀
 *       "label": "查天气",
 *       "description": "查询某城市未来天气",
 *       "path": "/v1/weather?city={{city}}&days={{days}}",
 *       "params": [ { "name": "city", "description": "城市名", "required": true },
 *                   { "name": "days", "description": "天数，默认 3" } ]
 *     }
 *   ]
 * }
 * ```
 * 路径 / 参数里写 `{{参数名}}`，调用时用模型给的实参替换（自动 URL 编码）。
 */
data class PluginParam(
    val name: String,
    val description: String = "",
    val required: Boolean = false,
)

data class PluginAction(
    val name: String,
    val label: String,
    val description: String,
    val path: String,
    val params: List<PluginParam> = emptyList(),
)

data class Plugin(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val description: String = "",
    val author: String = "",
    val homepage: String = "",
    val baseUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val actions: List<PluginAction> = emptyList(),
    /** 从哪里装的：local（导入）/ market（市场）。 */
    val source: String = "local",
    /** 用户是否启用（存 SharedPreferences，不写回 plugin.json）。 */
    val enabled: Boolean = true,
) {
    /** 清单原文，便于「查看 / 导出」。 */
    fun toJson(): String = JSONObject().apply {
        put("schema", 1)
        put("id", id); put("name", name); put("version", version)
        put("description", description); put("author", author); put("homepage", homepage)
        put("baseUrl", baseUrl)
        if (headers.isNotEmpty()) put("headers", JSONObject(headers as Map<*, *>))
        put("actions", org.json.JSONArray().also { arr ->
            actions.forEach { a ->
                arr.put(JSONObject().apply {
                    put("name", a.name); put("label", a.label); put("description", a.description)
                    put("path", a.path)
                    put("params", org.json.JSONArray().also { ps ->
                        a.params.forEach { p ->
                            ps.put(JSONObject().apply {
                                put("name", p.name); put("description", p.description); put("required", p.required)
                            })
                        }
                    })
                })
            }
        })
    }.toString(2)

    companion object {
        private val ID_RE = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")
        private val NAME_RE = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")

        /** 解析并校验；失败返回具体原因（给界面直接显示）。 */
        fun parse(text: String, source: String = "local"): Result<Plugin> = runCatching {
            val o = JSONObject(text)
            val id = o.optString("id").trim().lowercase()
            require(ID_RE.matches(id)) { "插件 id 只能用小写字母、数字、下划线或 -（1–40 位）" }
            val name = o.optString("name").trim().ifBlank { id }
            val baseUrl = o.optString("baseUrl").trim().ifBlank { o.optString("base_url").trim() }
            require(baseUrl.isNotBlank()) { "缺少 baseUrl（插件要访问的服务器地址）" }
            require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) { "baseUrl 必须以 http:// 或 https:// 开头" }
            val acts = o.optJSONArray("actions") ?: o.optJSONArray("tools")
                ?: throw IllegalArgumentException("至少要有 1 个动作（actions）")
            require(acts.length() > 0) { "至少要有 1 个动作（actions）" }
            val actions = ArrayList<PluginAction>(acts.length())
            for (i in 0 until acts.length()) {
                val a = acts.optJSONObject(i) ?: continue
                val an = a.optString("name").trim().lowercase()
                require(NAME_RE.matches(an)) { "第 ${i + 1} 个动作的 name 只能用小写字母、数字、下划线或 -" }
                val path = a.optString("path").trim().ifBlank { "/" }
                val params = ArrayList<PluginParam>()
                a.optJSONArray("params")?.let { ps ->
                    for (j in 0 until ps.length()) {
                        val p = ps.optJSONObject(j) ?: continue
                        val pn = p.optString("name").trim()
                        if (pn.isEmpty()) continue
                        params += PluginParam(pn, p.optString("description").trim(), p.optBoolean("required", false))
                    }
                }
                actions += PluginAction(
                    name = an,
                    label = a.optString("label").trim().ifBlank { an },
                    description = a.optString("description").trim(),
                    path = path,
                    params = params,
                )
            }
            require(actions.isNotEmpty()) { "动作列表为空" }
            val headers = LinkedHashMap<String, String>()
            o.optJSONObject("headers")?.let { h ->
                h.keys().forEach { k -> h.optString(k).takeIf { it.isNotBlank() }?.let { v -> headers[k] = v } }
            }
            Plugin(
                id = id, name = name,
                version = o.optString("version").ifBlank { "1.0.0" },
                description = o.optString("description").trim(),
                author = o.optString("author").trim(),
                homepage = o.optString("homepage").trim(),
                baseUrl = baseUrl.trimEnd('/'),
                headers = headers,
                actions = actions,
                source = source,
            )
        }
    }
}
