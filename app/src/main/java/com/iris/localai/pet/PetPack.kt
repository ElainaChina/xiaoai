package com.iris.localai.pet

import org.json.JSONArray
import org.json.JSONObject

/**
 * 桌宠形象包（v2）。
 *
 * 一个包 = 若干「片段」（clip），每个片段是一串透明帧 + 一次播多久；
 * 再加一组「池子」（pool）说明哪个场合从哪些片段里抽。引擎只认池子，不认具体名字，
 * 所以换形象只换资源、不用改代码。
 *
 * pack.json（v2）：
 * ```
 * {
 *   "format": 2, "id": "shenshen", "name": "鲸鱼娘", "size": 112,
 *   "clips": { "idle": { "ms": 10000, "loop": true, "frames": ["frames/idle_0.webp", …] } },
 *   "pools": {
 *     "idle": ["idle"], "turn": ["turn"], "drag": ["drag"],
 *     "clicks": ["click_a"], "impacts": ["impact"], "whisper": ["whisper_a"],
 *     "sleep": { "start": "sleep_start", "loop": "sleep_loop", "end": "sleep_end" },
 *     "workStatus": { "thinking": "ws_think", … },
 *     "random": ["rand_hug", …],
 *     "weights": { "idle": 10, "turn": 5, "random": 85 }
 *   },
 *   "lines": { "whisper": ["…"], "dream": ["…"], "status": { "thinking": "…" } }
 * }
 * ```
 * 兼容 v1（`states` + `fps`）：自动折成 idle/busy/done 三个循环片段。
 */
data class PetClip(
    /** 整段播放时长（毫秒）。 */
    val ms: Int,
    val frames: List<String>,
    val loop: Boolean = false,
) {
    /** 每帧间隔，夹在 55–400ms：太平滑没意义，太慢像卡住。 */
    val stepMs: Long get() = (ms.toLong() / frames.size.coerceAtLeast(1)).coerceIn(55L, 400L)
}

data class PetPack(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "",
    val license: String = "",
    val homepage: String = "",
    val sizeDp: Int = 112,
    val clips: Map<String, PetClip> = emptyMap(),
    /** 池名 → 片段名列表。 */
    val pools: Map<String, List<String>> = emptyMap(),
    /** 特殊池：睡觉三段、工作状态六档。 */
    val sleep: Map<String, String> = emptyMap(),
    val workStatus: Map<String, String> = emptyMap(),
    val weights: Map<String, Int> = emptyMap(),
    val whisperLines: List<String> = emptyList(),
    val dreamLines: List<String> = emptyList(),
    val statusLines: Map<String, String> = emptyMap(),
    /** true = 装机自带（assets/pets/<id>），不能删。 */
    val builtin: Boolean = false,
) {
    fun clip(name: String): PetClip? = clips[name]

    /** 从池里随机取一个片段名；池空返回 null。 */
    fun pick(pool: String, avoid: String? = null): String? {
        val all = pools[pool].orEmpty()
        if (all.isEmpty()) return null
        val list = if (avoid != null && all.size > 1) all.filter { it != avoid }.ifEmpty { all } else all
        return list[(Math.random() * list.size).toInt().coerceIn(0, list.size - 1)]
    }

    fun weight(key: String, fallback: Int): Int = (weights[key] ?: fallback).coerceAtLeast(0)

    /** 待机池里第一个能播的片段（兜底整天用）。 */
    val idleClip: String? get() = pools["idle"]?.firstOrNull { clips.containsKey(it) }

    /** 所有帧文件名（导入校验、预热用）。 */
    fun allFrames(): List<String> = clips.values.flatMap { it.frames }

    fun attribution(): String = listOfNotNull(
        author.takeIf { it.isNotBlank() },
        license.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    companion object {
        private val ID = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")

        fun parse(o: JSONObject, builtin: Boolean): PetPack? {
            val id = o.optString("id").trim().lowercase()
            if (!ID.matches(id)) return null
            val clips = LinkedHashMap<String, PetClip>()
            o.optJSONObject("clips")?.let { obj ->
                obj.keys().forEach { key ->
                    val c = obj.optJSONObject(key) ?: return@forEach
                    val arr = c.optJSONArray("frames") ?: return@forEach
                    val frames = frameList(arr)
                    if (frames.isEmpty()) return@forEach
                    val ms = c.optInt("ms", frames.size * 120).coerceIn(120, 60_000)
                    clips[key] = PetClip(ms, frames, c.optBoolean("loop", false))
                }
            }
            val pools = LinkedHashMap<String, List<String>>()
            var sleep = emptyMap<String, String>()
            var work = emptyMap<String, String>()
            var weights = emptyMap<String, Int>()
            o.optJSONObject("pools")?.let { p ->
                p.keys().forEach { key ->
                    when (val v = p.opt(key)) {
                        is JSONArray -> pools[key] = frameList(v)
                        is JSONObject -> when (key) {
                            "sleep" -> sleep = stringMap(v)
                            "workStatus" -> work = stringMap(v)
                            "weights" -> weights = intMap(v)
                            else -> pools[key] = v.keys().asSequence().mapNotNull { v.optString(it).ifBlank { null } }.toList()
                        }
                    }
                }
            }
            val lines = o.optJSONObject("lines")
            val whispers = lines?.optJSONArray("whisper")?.let { frameList(it) }.orEmpty()
            val dreams = lines?.optJSONArray("dream")?.let { frameList(it) }.orEmpty()
            val status = lines?.optJSONObject("status")?.let { stringMap(it) }.orEmpty()

            // v1 兼容：states + fps → 循环片段
            if (clips.isEmpty()) {
                val states = o.optJSONObject("states") ?: return null
                val fps = o.optInt("fps", 8).coerceIn(1, 24)
                val mapping = mapOf("idle" to "idle", "busy" to "busy", "done" to "done", "error" to "error")
                states.keys().forEach { k ->
                    val arr = states.optJSONArray(k) ?: return@forEach
                    val frames = frameList(arr)
                    if (frames.isEmpty()) return@forEach
                    clips[k] = PetClip(frames.size * 1000 / fps, frames, loop = true)
                }
                val idle = states.optJSONArray("idle")?.let { frameList(it) }.orEmpty()
                if (clips.isEmpty() || idle.isEmpty()) return null
                pools["idle"] = listOf("idle")
                if (clips.containsKey("busy")) pools["workStatusBusy"] = listOf("busy")
                if (clips.containsKey("done")) pools["clicks"] = listOf("done")
                mapping.keys.forEach { k -> if (clips.containsKey(k) && k != "idle") pools["legacy_$k"] = listOf(k) }
            }
            if (clips.isEmpty()) return null
            return PetPack(
                id = id,
                name = o.optString("name").trim().ifBlank { id },
                version = o.optString("version").ifBlank { "1.0.0" },
                author = o.optString("author").trim(),
                license = o.optString("license").trim(),
                homepage = o.optString("homepage").trim(),
                sizeDp = o.optInt("size", 112).coerceIn(48, 240),
                clips = clips,
                pools = pools,
                sleep = sleep,
                workStatus = work,
                weights = weights,
                whisperLines = whispers,
                dreamLines = dreams,
                statusLines = status,
                builtin = builtin,
            )
        }

        private fun frameList(arr: JSONArray): List<String> {
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val n = arr.optString(i).trim()
                if (n.isNotEmpty() && !n.contains("..") && !n.startsWith("/")) out += n
            }
            return out
        }

        private fun stringMap(o: JSONObject): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            o.keys().forEach { k -> o.optString(k).trim().takeIf { it.isNotEmpty() }?.let { out[k] = it } }
            return out
        }

        private fun intMap(o: JSONObject): Map<String, Int> {
            val out = LinkedHashMap<String, Int>()
            o.keys().forEach { k -> out[k] = o.optInt(k, 0) }
            return out
        }
    }
}
