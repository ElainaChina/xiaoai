package com.iris.localai.pet

import org.json.JSONObject

/**
 * 小艾桌宠（1.0.2-xiaoai 第 3 包）。
 *
 * 设计照 DSH Go 的宠物文档来，但砍掉了「养成」和「主动说话」——
 * 宠物只做一件事：**当状态指示灯**。它代替原来那个小球，用动作告诉你在干嘛：
 *
 *  - [PetState.IDLE]  待机（呼吸）
 *  - [PetState.BUSY]  小艾在思考 / 生成
 *  - [PetState.DONE]  刚答完（开心一下，然后回待机）
 *  - [PetState.ERROR] 出错了（回待机）
 *
 * 形象全部外置成「宠物包」：一个 zip，里面是 pack.json + 序列帧图片。
 * 引擎本身只有几百行代码，内置只带一只默认宠物（鲸鱼娘，18 帧 ≈ 420 KB），
 * 其余从插件市场 / 本地导入，删掉就没了。
 *
 * pack.json：
 * ```
 * {
 *   "format": 1, "id": "shenshen", "name": "鲸鱼娘", "version": "1.0.0",
 *   "author": "…", "license": "CC BY-NC-SA 4.0", "homepage": "…",
 *   "fps": 8,            // 每秒几帧，默认 8
 *   "size": 112,         // 屏幕上多高（dp）
 *   "states": { "idle": ["idle_0.webp", …], "busy": […], "done": […], "error": […] }
 * }
 * ```
 * 帧图支持 png / webp（带透明通道），建议高度 240–320 px。
 */
data class PetPack(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "",
    val license: String = "",
    val homepage: String = "",
    val fps: Int = 8,
    val sizeDp: Int = 112,
    /** 状态名 → 帧文件名（相对宠物包根目录）。 */
    val states: Map<String, List<String>> = emptyMap(),
    /** true = 装机自带（assets/pets/<id>），不能删。 */
    val builtin: Boolean = false,
) {
    /** 某个状态的帧；没有就用 idle 顶（宠物包可以只做待机）。 */
    fun frames(state: PetState): List<String> {
        val own = states[state.key].orEmpty().ifEmpty { states[PetState.IDLE.key].orEmpty() }
        return own
    }

    fun has(state: PetState): Boolean = !states[state.key].isNullOrEmpty()

    fun attribution(): String = listOfNotNull(
        author.takeIf { it.isNotBlank() },
        license.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    companion object {
        /** 解析；id 用小写字母数字 _ -，状态里没有帧就认为坏包。 */
        fun parse(o: JSONObject, builtin: Boolean): PetPack? {
            val id = o.optString("id").trim().lowercase()
            if (id.isEmpty() || !Regex("^[a-z0-9][a-z0-9_-]{0,39}$").matches(id)) return null
            val statesObj = o.optJSONObject("states") ?: return null
            val states = LinkedHashMap<String, List<String>>()
            statesObj.keys().forEach { k ->
                val arr = statesObj.optJSONArray(k) ?: return@forEach
                val list = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val n = arr.optString(i).trim()
                    if (n.isNotEmpty() && !n.contains("..") && !n.startsWith("/")) list += n
                }
                if (list.isNotEmpty()) states[k.lowercase()] = list
            }
            if (states.isEmpty()) return null
            return PetPack(
                id = id,
                name = o.optString("name").trim().ifBlank { id },
                version = o.optString("version").ifBlank { "1.0.0" },
                author = o.optString("author").trim(),
                license = o.optString("license").trim(),
                homepage = o.optString("homepage").trim(),
                fps = o.optInt("fps", 8).coerceIn(1, 24),
                sizeDp = o.optInt("size", 112).coerceIn(48, 240),
                states = states,
                builtin = builtin,
            )
        }
    }
}

/** 宠物状态。名字同时是 pack.json 里的键。 */
enum class PetState(val key: String) {
    IDLE("idle"),
    BUSY("busy"),
    DONE("done"),
    ERROR("error"),
}
