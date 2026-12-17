package com.iris.localai.ui.toolbox

import com.iris.localai.agent.web.SafeHttpClient
import org.json.JSONObject

/**
 * 形象包市场：跟插件市场同一个仓库（`ElainaChina/xiaoai-market`），多一个 `pets.json`。
 *
 * 设计原则：APK 里只带一个很小的基础包（呼吸 / 点一下 / 睡觉），完整动作包放市场按需下载，
 * 免得为了几十段动画把安装包撑到五十多兆。下载下来还是普通 zip，走 PetStore.install 那一套。
 */
object PetMarket {
    const val INDEX_URL = "https://raw.githubusercontent.com/ElainaChina/xiaoai-market/main/pets.json"
    private const val MAX_ZIP = 64 * 1024 * 1024

    data class Entry(
        val id: String,
        val name: String,
        val author: String,
        val desc: String,
        val sizeMb: String,
        val frames: Int,
        val zip: String,
    )

    fun parse(text: String): List<Entry> {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val arr = o.optJSONArray("pets") ?: return emptyList()
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optString("id").trim()
            val zip = p.optString("zip").trim()
            if (id.isEmpty() || zip.isEmpty()) continue
            out += Entry(
                id = id,
                name = p.optString("name").ifBlank { id },
                author = p.optString("author").trim(),
                desc = p.optString("description").trim(),
                sizeMb = p.optString("size").trim(),
                frames = p.optInt("frames", 0),
                zip = zip,
            )
        }
        return out
    }

    private fun headers() = mapOf("User-Agent" to "Xiaoai-Market/1.0", "Accept" to "*/*")

    fun fetchIndex(): String {
        val r = SafeHttpClient().get(INDEX_URL, headers(), 512 * 1024)
        if (r.code !in 200..299) throw IllegalStateException("HTTP ${r.code}")
        return String(r.body, Charsets.UTF_8)
    }

    fun download(url: String): ByteArray {
        val r = SafeHttpClient().get(url, headers(), MAX_ZIP)
        if (r.code !in 200..299) throw IllegalStateException("HTTP ${r.code}")
        return r.body
    }
}
