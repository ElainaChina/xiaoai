package com.iris.localai.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** 一个导入好的 Live2D 模型（Cubism 3/4/5 的 runtime 目录）。 */
data class L2dModel(
    val id: String,
    /** 显示名：一般就是模型所在文件夹的名字。 */
    val name: String,
    val dir: File,
    /** `.model3.json` 的绝对路径。 */
    val entry: File,
) {
    fun exists(): Boolean = entry.isFile
}

/**
 * Live2D 模型仓库：`filesDir/l2d/<id>/`。
 *
 * 和 [PetStore] 的帧包完全分开存：帧包是「一张张图」，Live2D 是「.moc3 + 贴图 + json」，
 * 播放内核也不一样（帧包走 PetPlayer，Live2D 走 WebView）。两者只能有一个生效，
 * 谁在 [L2dStore.activeId] 里，悬浮窗就画谁。
 */
class L2dStore(context: Context) {
    private val ctx = context.applicationContext ?: context
    private val root = File(ctx.filesDir, "l2d")
    private val prefs = ctx.getSharedPreferences("xiaoai_l2d", Context.MODE_PRIVATE)

    /** 当前生效的 Live2D 模型；空 = 用帧包（或什么都没开）。 */
    var activeId: String
        get() = prefs.getString("active", "") ?: ""
        set(v) = prefs.edit().putString("active", v).apply()

    /** 屏幕上显示多高（dp），0 = 用默认 140。 */
    var sizeDp: Int
        get() = prefs.getInt("size", 0)
        set(v) = prefs.edit().putInt("size", v.coerceIn(60, 240)).apply()

    fun list(): List<L2dModel> {
        root.mkdirs()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { read(it) }
            .sortedBy { it.name }
    }

    fun active(): L2dModel? {
        val all = list()
        return all.firstOrNull { it.id == activeId } ?: all.firstOrNull()
    }

    /** 自检：model3.json 里点名的文件，磁盘上到底有没有。返回缺的相对路径。 */
    fun missing(m: L2dModel): List<String> {
        val out = ArrayList<String>()
        runCatching {
            val base = m.entry.parentFile ?: m.dir
            val refs = ArrayList<String>()
            val json = JSONObject(m.entry.readText())
            val fr = json.optJSONObject("FileReferences") ?: JSONObject()
            fr.optString("Moc").takeIf { it.isNotBlank() }?.let { refs += it }
            fr.optJSONArray("Textures")?.let { a -> for (i in 0 until a.length()) refs += a.optString(i) }
            fr.optString("Physics").takeIf { it.isNotBlank() }?.let { refs += it }
            fr.optString("Pose").takeIf { it.isNotBlank() }?.let { refs += it }
            fr.optString("DisplayInfo").takeIf { it.isNotBlank() }?.let { refs += it }
            fr.optJSONArray("Expressions")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.optString("File")?.takeIf { it.isNotBlank() }?.let { refs += it }
            }
            fr.optJSONObject("Motions")?.let { ms ->
                val keys = ms.keys()
                while (keys.hasNext()) {
                    val arr = ms.optJSONArray(keys.next()) ?: continue
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("File")?.takeIf { it.isNotBlank() }?.let { refs += it }
                }
            }
            refs.forEach { r ->
                val rel = r.replace('\\', '/')
                val f = File(base, rel)
                if (!f.isFile) out += if (rel.contains("..")) rel + "（引用了模型文件夹外面，打包时被跳过了）" else rel
            }
        }
        return out
    }

    fun remove(id: String) {
        File(root, id).let { if (it.exists()) it.deleteRecursively() }
        if (activeId == id) activeId = ""
    }

    private fun read(dir: File): L2dModel? = runCatching {
        val meta = File(dir, "meta.json")
        val entryRel = if (meta.isFile) JSONObject(meta.readText()).optString("entry", "") else ""
        val fallback = dir.walkTopDown().firstOrNull { it.name.endsWith(".model3.json", true) }
        val entry = if (entryRel.isNotBlank()) File(dir, entryRel) else fallback
        if (entry == null || !entry.isFile) return null
        val name = if (meta.isFile) JSONObject(meta.readText()).optString("name", dir.name) else dir.name
        L2dModel(dir.name, name.ifBlank { dir.name }, dir, entry)
    }.getOrNull()

    /**
     * 导入一个 zip：只挑 runtime 需要的文件，PSD / PSB / cmo3 一律跳过。
     * [open] 会被调用两次（第一次定位 `.model3.json`，第二次真正解压），传 `::reopen` 即可。
     */
    fun importZip(open: () -> InputStream?, rawName: String): Result<L2dModel> = runCatching {
        val entryPath = findEntry(open()) ?: throw IllegalStateException("压缩包里没找到 .model3.json")
        val prefix = entryPath.substringBeforeLast('/', "")
        val id = modelId(rawName)
        val tmp = File(root, "$id.tmp").apply { deleteRecursively(); mkdirs() }

        var moc3 = false
        var kept = 0L
        open()?.use { ins ->
            ZipInputStream(ins.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    val name = e.name.replace('\\', '/')
                    if (!e.isDirectory && keep(name, prefix, e.size)) {
                        val rel = if (prefix.isBlank()) name else name.removePrefix("$prefix/")
                        if (rel.isNotBlank() && !rel.startsWith("..")) {
                            val out = File(tmp, rel)
                            out.parentFile?.mkdirs()
                            out.outputStream().use { o -> zip.copyTo(o) }
                            kept += out.length()
                            if (rel.endsWith(".moc3", true)) moc3 = true
                        }
                    }
                    zip.closeEntry()
                    e = zip.nextEntry
                }
            }
        }
        if (!moc3) throw IllegalStateException("压缩包里没找到 .moc3（可能只放了 PSD）")
        if (kept <= 0L) throw IllegalStateException("没解出任何文件")

        val entry = tmp.walkTopDown().firstOrNull { it.name.endsWith(".model3.json", true) }
            ?: throw IllegalStateException(".model3.json 不在解出来的文件里")
        val finalDir = File(root, id).apply { deleteRecursively() }
        if (!tmp.renameTo(finalDir)) throw IllegalStateException("存不下，检查剩余空间")
        val entryInFinal = File(finalDir, entry.relativeTo(tmp).path)
        File(finalDir, "meta.json").writeText(
            JSONObject().put("name", displayName(rawName)).put("entry", entryInFinal.relativeTo(finalDir).path).toString()
        )
        // 贴图瘦身：有的模型用 4096×4096 的贴图，一张就是 64MB 显存，五张直接超出
        // WebView 的纹理预算——表现就是「形状对、颜色全黑」。桌宠最大也就 200dp，
        // 缩到 1024 肉眼无差，显存降到 1/16。
        runCatching { shrinkTextures(finalDir, entryInFinal) }

        val model = L2dModel(id, displayName(rawName), finalDir, entryInFinal)
        val gone = missing(model)
        val hard = gone.filter { it.endsWith(".moc3", true) || it.endsWith(".png", true) || it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) || it.endsWith(".webp", true) }
        if (hard.isNotEmpty()) {
            throw IllegalStateException("模型缺文件：" + hard.take(3).joinToString("、") + if (hard.size > 3) " 等 ${hard.size} 个" else "")
        }
        runCatching {
            File(finalDir, "meta.json").writeText(
                JSONObject().put("name", model.name).put("entry", entryInFinal.relativeTo(finalDir).path)
                    .put("missing", gone.size).toString()
            )
        }
        model
    }

    /** 把超过 [MAX_TEXTURE] 像素的贴图等比缩小、原地覆盖（名字不变，json 不用改）。 */
    private fun shrinkTextures(dir: File, entry: File) {
        val json = runCatching { JSONObject(entry.readText()) }.getOrNull() ?: return
        val arr = json.optJSONObject("FileReferences")?.optJSONArray("Textures") ?: return
        val base = entry.parentFile ?: return
        for (i in 0 until arr.length()) {
            val rel = arr.optString(i).replace('\\', '/')
            if (rel.isBlank()) continue
            val f = File(base, rel)
            if (!f.isFile) continue
            val bound = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bound)
            val max = maxOf(bound.outWidth, bound.outHeight)
            if (max <= MAX_TEXTURE) continue
            var sample = 1
            while (max / sample > MAX_TEXTURE) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(f.absolutePath, opts) ?: continue
            runCatching {
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bmp.recycle()
        }
    }

    /** 第一遍：找出层级最浅的那个 `.model3.json`，返回它在 zip 里的路径。 */
    private fun findEntry(ins: InputStream?): String? {
        if (ins == null) return null
        var best: String? = null
        ins.use {
            ZipInputStream(it.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    val n = e.name.replace('\\', '/')
                    if (!e.isDirectory && n.endsWith(".model3.json", true) && !n.contains("__MACOSX")) {
                        if (best == null || n.count { c -> c == '/' } < best!!.count { c -> c == '/' }) best = n
                    }
                    zip.closeEntry()
                    e = zip.nextEntry
                }
            }
        }
        return best
    }

    private fun keep(name: String, prefix: String, size: Long): Boolean {
        if (prefix.isNotBlank() && !name.startsWith("$prefix/")) return false
        if (name.contains("__MACOSX")) return false
        val lower = name.lowercase()
        if (lower.endsWith(".psd") || lower.endsWith(".psb") || lower.endsWith(".cmo3") || lower.endsWith(".can3")) return false
        if (size > 40L * 1024 * 1024) return false
        return lower.endsWith(".moc3") || lower.endsWith(".json") || lower.endsWith(".png") ||
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp") ||
            lower.endsWith(".mtn") || lower.endsWith(".wav") || lower.endsWith(".mp3")
    }

    /** 从文件名里抠出个好听的名字：去掉扩展名、版本号、括号备注。 */
    private fun displayName(raw: String): String {
        var n = raw.substringBeforeLast('.').replace('_', ' ').trim()
        n = n.replace(Regex("""[（(\[].*?[)）\]]"""), "").trim()
        n = n.replace(Regex("""\s*v?\d+(\.\d+)*$""", RegexOption.IGNORE_CASE), "").trim()
        return n.ifBlank { "Live2D 模型" }.take(24)
    }

    private fun modelId(raw: String): String {
        val base = raw.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val h = Integer.toHexString(raw.hashCode())
        return (base.ifBlank { "l2d" }.take(20)) + "-" + h.takeLast(4)
    }

    companion object {
        /** 贴图长边上限：再大只会吃显存，桌宠根本用不到。 */
        private const val MAX_TEXTURE = 1024
    }
}
