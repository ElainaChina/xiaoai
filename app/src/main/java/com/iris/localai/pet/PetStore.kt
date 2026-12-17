package com.iris.localai.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 宠物包仓库：`filesDir/pets/<id>/`（用户装的） + `assets/pets/<id>/`（内置）。
 *
 * 开关与当前形象记在 SharedPreferences：`xiaoai_pet`。
 * 没有任何联网逻辑——装包只用本地文件 / 智能体写出来的 zip。
 */
class PetStore(context: Context) {
    private val ctx = context.applicationContext ?: context
    private val root = File(ctx.filesDir, "pets")
    private val prefs = ctx.getSharedPreferences("xiaoai_pet", Context.MODE_PRIVATE)

    // 一帧 225×248 解码后约 220 KB；16 MB 够装一整段动画，切段时不至于每帧都重新解磁盘
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    val enabled: Boolean get() = prefs.getBoolean("enabled", false)
    fun setEnabled(on: Boolean) = prefs.edit().putBoolean("enabled", on).apply()

    /** 用户选的形象；没选过 = 内置第一只。 */
    var activeId: String
        get() = prefs.getString("active", "") ?: ""
        set(v) = prefs.edit().putString("active", v).apply()

    /** 碎碎念：自己每隔几分钟冒一句话。 */
    var whisperOn: Boolean
        get() = prefs.getBoolean("whisper", true)
        set(v) = prefs.edit().putBoolean("whisper", v).apply()

    /** 睡着：不掷骰、不碎碎念、不播状态。 */
    var sleeping: Boolean
        get() = prefs.getBoolean("sleeping", false)
        set(v) = prefs.edit().putBoolean("sleeping", v).apply()

    /** 闲逛：没人管的时候自己在屏幕上飘来飘去。 */
    var roamOn: Boolean
        get() = prefs.getBoolean("roam", true)
        set(v) = prefs.edit().putBoolean("roam", v).apply()

    /** 状态联动：忙 / 成功 / 出错时换动作。 */
    var statusOn: Boolean
        get() = prefs.getBoolean("status", true)
        set(v) = prefs.edit().putBoolean("status", v).apply()

    /** 屏幕上的高度（dp）；0 = 用宠物包自带的值。 */
    var sizeDp: Int
        // 素材只有 288×324，超过 140 dp 就是硬放大发虚，读到越界值顺手夹回去
        get() = prefs.getInt("size", 0).let { if (it > 140) 140 else it }
        set(v) = prefs.edit().putInt("size", v.coerceIn(0, 140)).apply()

    fun list(): List<PetPack> {
        val out = ArrayList<PetPack>()
        // 内置
        runCatching {
            ctx.assets.list("pets")?.sorted()?.forEach { id ->
                runCatching {
                    ctx.assets.open("pets/$id/pack.json").use { ins ->
                        PetPack.parse(JSONObject(ins.readBytes().toString(Charsets.UTF_8)), builtin = true)
                    }
                }.getOrNull()?.let { out += it }
            }
        }
        // 用户导入
        runCatching {
            root.listFiles()?.sortedBy { it.name }?.forEach { dir ->
                val f = File(dir, "pack.json")
                if (f.isFile) runCatching { PetPack.parse(JSONObject(f.readText()), builtin = false) }.getOrNull()?.let { out += it }
            }
        }
        return out
    }

    /** 当前生效的宠物包（开关关掉或都坏了 → null）。 */
    fun active(): PetPack? {
        val all = list()
        return all.firstOrNull { it.id == activeId } ?: all.firstOrNull { it.builtin } ?: all.firstOrNull()
    }

    /** 装一个宠物包（zip：根目录或任意一层里有 pack.json + 帧图）。返回包信息。 */
    fun install(zip: ByteArray): Result<PetPack> = runCatching {
        // 先解到临时目录，读完 pack.json 再定 id，避免半截包留在正式目录
        val tmp = File(ctx.cacheDir, "pet_import_" + System.currentTimeMillis())
        tmp.mkdirs()
        try {
            var total = 0L
            ZipInputStream(zip.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        val name = e.name.replace('\\', '/').trimStart('/')
                        // 防 zip 路径穿越，只认常见图片与 pack.json
                        require(!name.contains("..")) { "宠物包里有非法路径" }
                        val leaf = name.substringAfterLast('/')
                        val ok = leaf == "pack.json" || leaf.endsWith(".png", true) || leaf.endsWith(".webp", true) ||
                            leaf.endsWith(".jpg", true) || leaf.endsWith(".jpeg", true)
                        if (ok) {
                            val bytes = z.readBytes()
                            total += bytes.size
                            require(total < 64L * 1024 * 1024) { "宠物包太大（上限 64 MB）" }
                            val out = File(tmp, name)
                            out.parentFile?.mkdirs()
                            out.writeBytes(bytes)
                        }
                    }
                    e = z.nextEntry
                }
            }
            val packFile = tmp.walkTopDown().firstOrNull { it.isFile && it.name == "pack.json" }
                ?: throw IllegalArgumentException("宠物包里没有 pack.json")
            val packDir = packFile.parentFile ?: throw IllegalArgumentException("宠物包结构不对")
            val pack = PetPack.parse(JSONObject(packFile.readText()), builtin = false)
                ?: throw IllegalArgumentException("pack.json 格式不对")
            // 帧图要对得上
            pack.allFrames().forEach { f -> require(File(packDir, f).isFile) { "缺少帧图：$f" } }
            sameAs(pack, packDir)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** 直接从一个文件夹装（智能体让 AI 做宠物时不用现打 zip）。 */
    fun installDir(dir: File): Result<PetPack> = runCatching {
        val packFile = File(dir, "pack.json").takeIf { it.isFile }
            ?: dir.walkTopDown().firstOrNull { it.isFile && it.name == "pack.json" }
            ?: throw IllegalArgumentException("这个文件夹里没有 pack.json")
        val packDir = packFile.parentFile ?: throw IllegalArgumentException("宠物包结构不对")
        val pack = PetPack.parse(JSONObject(packFile.readText()), builtin = false)
            ?: throw IllegalArgumentException("pack.json 格式不对")
        pack.allFrames().forEach { f -> require(File(packDir, f).isFile) { "缺少帧图：$f" } }
        sameAs(pack, packDir)
    }

    /** 校验完的包落到正式目录，并清掉旧的同名包。 */
    private fun sameAs(pack: PetPack, packDir: File): PetPack {
        val dest = File(root, pack.id)
        dest.deleteRecursively()
        dest.mkdirs()
        packDir.copyRecursively(dest, overwrite = true)
        cache.evictAll()
        return pack
    }

    fun uninstall(id: String): Boolean {
        val p = list().firstOrNull { it.id == id } ?: return false
        if (p.builtin) return false
        File(root, id).deleteRecursively()
        cache.evictAll()
        if (activeId == id) activeId = ""
        return true
    }

    /** 这一帧解过没有（播放器用来决定要不要提前解下一帧）。 */
    fun cached(key: String): Boolean = cache.get(key) != null

    /** 换形象后画面没刷新时用：把解好的帧全丢掉。 */
    fun clearCache() = cache.evictAll()

    /** 读一帧（带内存缓存）。 */
    fun frame(pack: PetPack, name: String): Bitmap? {
        val key = "${pack.id}/$name"
        cache.get(key)?.let { return it }
        val bmp = runCatching {
            val bytes = if (pack.builtin) ctx.assets.open("pets/${pack.id}/$name").use { it.readBytes() }
            else File(File(root, pack.id), name).readBytes()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

}
