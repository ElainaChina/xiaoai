package com.iris.localai.pet

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * 屏幕上的桌宠本体。
 *
 * 动画结构照 VPet 的做法：动作先按**类别**分（呼吸 / 空闲 / 待机变体 / 走动 / 摸头 / 戳 /
 * 被拎起 / 睡 / 工作 / 说话 / 撞击 / 情绪），每一类再按**状态**（平时、忙、出错）和
 * **段**（开始 → 循环 → 结束）取素材。包里有哪几档就用哪几档，缺的自动退回通用档，
 * 所以同一个形象包可以随着素材变多越来越细，代码不用改。
 *
 * 节奏沿用 dsh-pet 的规矩：一段播完回呼吸，几秒后才掷一次骰子，绝大多数时候只是呼吸，
 * 偶尔小动作，偶尔自己飘一段路。不做养成、不主动聊天。
 */
class PetPlayer(context: Context, private val store: PetStore) : FrameLayout(context), PetFace {

    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }
    private val handler = Handler(Looper.getMainLooper())

    var pack: PetPack? = null
        private set

    private var clip: PetClip? = null
    private var current = ""
    private var index = 0
    private var playing = false
    private var onceMode = false
    private var onEnd: (() -> Unit)? = null

    /** 动作链：开始 → 循环 × N → 结束，一段接一段播。 */
    private var chain: List<String> = emptyList()
    private var chainPos = 0
    private var chainAfter: (() -> Unit)? = null

    /** 当前状态：决定同一个动作用哪一档素材。 */
    private var mode = MODE_NORMAL
    private var busy = false
    private var sleeping = false
    private var dragging = false
    private var paused = false
    private var roaming = false

    /** 下一帧的绝对时刻（uptimeMillis）。按帧率累加，不靠每次延迟累加，避免误差滚雪球。 */
    private var nextAt = 0L

    private var lastAction = ""
    private var touchCount = 0
    private var touchAt = 0L

    /** 播碎碎念 / 状态台词时回调给外面弹气泡。 */
    override var onSay: ((String) -> Unit)? = null

    /** 想自己飘一段路。没人接就原地待着。 */
    override var onRoam: (() -> Unit)? = null

    init {
        addView(image)
        isClickable = false
        alpha = 1f
    }

    // ---------------------------------------------------------------- 绑定与生命周期

    fun bind(newPack: PetPack, sizePx: Int) {
        pack = newPack
        // 窗口大小由 FloatingService 的 WindowManager.LayoutParams 决定，这里只跟随；
        // 还没 addView 时 layoutParams 为 null，不能硬塞（会 NPE：Layout parameters cannot be null）
        layoutParams?.let { it.width = sizePx; it.height = sizePx }
        preload(newPack.idleClip)
        idle()
    }

    /** 贴边半隐时停表（省电），回来再继续。 */
    override fun pause() {
        paused = true
        playing = false
        chain = emptyList(); chainAfter = null
        handler.removeCallbacksAndMessages(null)
    }

    override fun resume() {
        if (!paused) return
        paused = false
        if (sleeping) sleepLoop() else idle()
    }

    override fun release() {
        handler.removeCallbacksAndMessages(null)
        playing = false
        chain = emptyList(); chainAfter = null
        clip = null
        image.setImageDrawable(null)
        onSay = null
        onRoam = null
    }

    // ---------------------------------------------------------------- 对外状态

    /** 小艾在忙 / 忙完了。 */
    override fun setBusy(b: Boolean) {
        if (busy == b) return
        busy = b
        if (paused || sleeping || dragging) {
            mode = if (b) MODE_BUSY else MODE_NORMAL
            return
        }
        if (b) {
            mode = MODE_BUSY
            sayStatus("working")
            playWorkLoop()
        } else {
            mode = MODE_NORMAL
            sayStatus("success")
            playSeq("happy", 1) { idle() }
        }
    }

    /** 出错：垂头叹气一下，然后回待机。 */
    override fun failed() {
        if (paused || sleeping) return
        mode = MODE_ERROR
        sayStatus("error")
        playSeq("sad", 1) { mode = MODE_NORMAL; idle() }
    }

    /** 戳身体 / 点一下。 */
    override fun tapped() {
        if (paused) return
        if (sleeping) { setSleeping(false); return }
        bumpTouch()
        playSeq("touch_body", 1, legacyPool = "clicks") { idle() }
    }

    /** 摸头：点上半部分算摸头，跟戳分开演。 */
    override fun stroke() {
        if (paused) return
        if (sleeping) { setSleeping(false); return }
        val n = bumpTouch()
        // 连续摸到第 3 下才吭声，别一点就说话
        if (n % 3 == 0) sayStatus("stroke")
        playSeq("touch_head", 1, legacyPool = "clicks") { idle() }
    }

    /** 2.5 秒内的连续触碰算一拨，返回这一拨的第几下。 */
    private fun bumpTouch(): Int {
        val now = System.currentTimeMillis()
        if (now - touchAt > 2_500L) touchCount = 0
        touchAt = now
        touchCount++
        return touchCount
    }

    /** 被按住 / 悬空拖拽中。 */
    override fun setDragging(on: Boolean) {
        if (dragging == on) return
        dragging = on
        if (paused) return
        if (on) {
            chain = emptyList(); chainAfter = null
            val name = pack?.pickAction("raised_static", mode, "loop")
                ?: pack?.pick("drag")
            if (name != null) {
                val c = pack?.clip(name) ?: return
                preload(name)
                clip = c; current = name; index = 0; playing = true; onceMode = false; onEnd = null
                handler.removeCallbacks(tick); handler.removeCallbacks(oneShotEnd)
                show()
                if (c.frames.size > 1) tickFrom(c) else handler.postDelayed(oneShotEnd, c.ms.toLong().coerceAtLeast(300))
            } else idle()
        } else {
            idle()
        }
    }

    /** 撞到屏幕边 / 落地时的反应。 */
    fun impact() {
        if (paused || sleeping) return
        playSeq("impact", 1, legacyPool = "impacts") { idle() }
    }

    /** 碎碎念：播一段 + 冒一句话。 */
    override fun whisper() {
        if (paused || sleeping) return
        val line = pack?.whisperLines?.takeIf { it.isNotEmpty() }?.random()
        if (line != null) onSay?.invoke(line)
        playSeq("say", 1, legacyPool = "whisper") { idle() }
    }

    /** 睡 / 醒（三段：入睡 → 循环 → 醒来）。 */
    override fun setSleeping(on: Boolean) {
        if (sleeping == on) return
        sleeping = on
        if (paused) return
        if (on) {
            handler.removeCallbacks(roll)
            chain = emptyList(); chainAfter = null
            val start = pack?.pickAction("sleep", MODE_NORMAL, "start")
                ?: pack?.sleep?.get("start")
            if (start != null) playOnce(start) { sleepLoop() } else sleepLoop()
        } else {
            handler.removeCallbacks(roll)
            val end = pack?.pickAction("sleep", MODE_NORMAL, "end")
                ?: pack?.sleep?.get("end")
            if (end != null) playOnce(end) { idle() } else idle()
        }
    }

    override val isSleeping: Boolean get() = sleeping

    /** 出门溜达开始了 / 回来了。 */
    override fun setRoaming(on: Boolean) {
        if (roaming == on) return
        roaming = on
        if (!on) {
            if (!paused && !sleeping && !dragging && !busy) scheduleRoll()
        }
    }

    /** 开始飘一段：先摆好姿态，再让外面挪窗口（方向由外面按位置决定）。 */
    fun startRoam() {
        if (paused || sleeping || dragging || busy) return
        val host = onRoam ?: return
        roaming = true
        if (pack?.hasType("move") == true) {
            playSeq("move", 2)
        } else {
            // 没有走路素材：用呼吸帧漂过去（鲸鱼娘是浮着的，滑行反而合理）
            playIdleLoop()
        }
        host.invoke()
    }

    /** Q 弹挤压：点一下、落地都用它。 */
    fun squash(depth: Float = 0.16f) {
        val d = depth.coerceIn(0.04f, 0.35f)
        animate().cancel()
        animate().scaleX(1f + d * 0.55f).scaleY(1f - d).setDuration(80).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
        }.start()
    }

    // ---------------------------------------------------------------- 播放核心

    /** 后台把某一段的帧读进内存缓存，播到它时不再碰磁盘。 */
    private fun preload(name: String?) {
        val p = pack ?: return
        val c = name?.let { p.clip(it) } ?: return
        Thread {
            c.frames.forEach { store.frame(p, it) }
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun sayStatus(key: String) {
        val text = pack?.statusLines?.get(key)?.takeIf { it.isNotBlank() } ?: return
        onSay?.invoke(text)
    }

    /**
     * 按类别播一串：有 single 就播 single；否则开始 → 循环 × loops → 结束。
     * 老包（v2）没有类别，这里会返回空，由调用方退回池子。
     */
    private fun playSeq(
        type: String,
        loops: Int,
        legacyPool: String? = null,
        after: (() -> Unit)? = null,
    ) {
        val p = pack
        if (p == null || !p.hasType(type)) {
            // 老包（v2）没有类别：退回原来的池子，别让点击变成没反应
            val fb = legacyPool?.let { p?.pick(it, current) }
            if (fb != null) playOnce(fb) { if (after != null) after.invoke() else idle() }
            else if (after != null) after.invoke() else idle()
            return
        }
        val names = ArrayList<String>()
        val single = p.pickAction(type, mode, "single", lastAction)
        if (single != null) {
            names += single
        } else {
            p.pickAction(type, mode, "start")?.let { names += it }
            val loop = p.pickAction(type, mode, "loop")
            if (loop != null) repeat(loops.coerceAtLeast(1)) { names += loop }
            p.pickAction(type, mode, "end")?.let { names += it }
        }
        if (names.isEmpty()) {
            if (after != null) after.invoke() else idle()
            return
        }
        lastAction = names.last()
        playChain(names, after)
    }

    private fun playChain(names: List<String>, after: (() -> Unit)?) {
        chain = names
        chainPos = 0
        chainAfter = after
        nextInChain()
    }

    private fun nextInChain() {
        if (chainPos >= chain.size) {
            val cb = chainAfter
            chain = emptyList(); chainAfter = null
            if (cb != null) cb.invoke() else idle()
            return
        }
        val name = chain[chainPos++]
        playOnce(name) { nextInChain() }
    }

    /** 播一段（循环段也只播一轮），播完回调。 */
    private fun playOnce(name: String, after: (() -> Unit)?) {
        val c = pack?.clip(name) ?: run { if (after != null) after.invoke() else idle(); return }
        preload(name)
        clip = c
        current = name
        index = 0
        playing = true
        onceMode = true
        onEnd = after
        handler.removeCallbacks(tick); handler.removeCallbacks(oneShotEnd)
        show()
        if (c.frames.size > 1) tickFrom(c) else handler.postDelayed(oneShotEnd, c.ms.toLong().coerceAtLeast(300))
    }

    /** 忙的时候一直播工作循环，直到 setBusy(false)。 */
    private fun playWorkLoop() {
        val p = pack ?: return
        val pick = p.pickAction("work", MODE_BUSY, "loop")
            ?: p.pickAction("work", MODE_BUSY, "single")
            // 老包的六档工作状态
            ?: p.workStatus?.get("working")
        if (pick == null) { playIdleLoop(); return }
        val c = p.clip(pick) ?: return
        preload(pick)
        chain = emptyList(); chainAfter = null
        clip = c; current = pick; index = 0; playing = true; onceMode = c.frames.size <= 1; onEnd = null
        handler.removeCallbacks(tick); handler.removeCallbacks(oneShotEnd)
        show()
        if (c.frames.size > 1) tickFrom(c) else handler.postDelayed(oneShotEnd, c.ms.toLong().coerceAtLeast(300))
    }

    private fun sleepLoop() {
        val p = pack ?: return
        val name = p.pickAction("sleep", MODE_NORMAL, "loop") ?: p.sleep?.get("loop") ?: p.idleClip
        if (name == null) return
        val c = p.clip(name) ?: return
        preload(name)
        chain = emptyList(); chainAfter = null
        clip = c; current = name; index = 0; playing = true; onceMode = false; onEnd = null
        handler.removeCallbacks(tick); handler.removeCallbacks(oneShotEnd)
        show()
        if (c.frames.size > 1) tickFrom(c) else handler.postDelayed(oneShotEnd, c.ms.toLong().coerceAtLeast(300))
    }

    private fun finish() {
        playing = false
        val cb = onEnd
        onEnd = null
        if (cb != null) cb.invoke() else idle()
    }

    /** 呼吸循环（最常出现的状态）。 */
    private fun playIdleLoop() {
        val p = pack ?: return
        val name = p.idleClip ?: return
        val c = p.clip(name) ?: return
        preload(name)
        chain = emptyList(); chainAfter = null
        clip = c; current = name; index = 0; playing = true; onceMode = false; onEnd = { idle() }
        handler.removeCallbacks(tick); handler.removeCallbacks(oneShotEnd)
        show()
        if (c.frames.size > 1) tickFrom(c) else handler.postDelayed(oneShotEnd, c.ms.toLong().coerceAtLeast(300))
    }

    /** 回待机：呼吸，并安排下一次掷骰。 */
    private fun idle() {
        if (paused) return
        if (sleeping) { sleepLoop(); return }
        if (busy) { playWorkLoop(); return }
        playIdleLoop()
        scheduleRoll()
    }

    // ---------------------------------------------------------------- 掷骰子

    private val roll = object : Runnable {
        override fun run() {
            if (paused || sleeping || busy || dragging || roaming) return
            val p = pack ?: return
            // 只有在呼吸时才掷骰：别在摸头 / 碎碎念半途插一段新的
            if (current != p.idleClip) return
            val wDefault = p.weight("default", 30)
            val wIdel = p.weight("idel", 34)
            val wState1 = p.weight("state1", 8)
            val wState2 = p.weight("state2", 8)
            val wMove = if (store.roamOn && onRoam != null) p.weight("move", 16) else 0
            val total = (wDefault + wIdel + wState1 + wState2 + wMove).coerceAtLeast(1)
            var r = (Math.random() * total).toInt()
            if (r < wDefault) { scheduleRoll(); return }
            r -= wDefault
            if (r < wIdel) { playBucket("idel"); return }
            r -= wIdel
            if (r < wState1) { playBucket("state1"); return }
            r -= wState1
            if (r < wState2) { playBucket("state2"); return }
            // 走动
            if (onRoam == null || !store.roamOn) { scheduleRoll(); return }
            startRoam()
        }
    }

    private fun playBucket(bucket: String) {
        val p = pack ?: return
        if (p.hasType(bucket)) { playSeq(bucket, 1) { idle() }; return }
        // 老包退回池子：随机小动作 / 转身
        val fallback = when (bucket) {
            "idel" -> p.pick("random", current)
            else -> p.pick("turn", current) ?: p.pick("random", current)
        }
        if (fallback != null) playOnce(fallback) { idle() } else scheduleRoll()
    }

    private fun scheduleRoll() {
        handler.removeCallbacks(roll)
        // 5–14 秒看一眼：比之前更疏一点，安静待着才是常态
        handler.postDelayed(roll, 5_000L + (Math.random() * 9_000).toLong())
    }

    /** 单帧片段的收尾定时器；换动作时要能取消，否则会把新动作顶掉。 */
    private val oneShotEnd = Runnable { finish() }

    /** 从当前这一帧开始排下一帧：以绝对时刻为准，慢一点也不会越滚越慢。 */
    private fun tickFrom(c: PetClip) {
        handler.removeCallbacks(tick)
        nextAt = android.os.SystemClock.uptimeMillis() + c.stepMs
        handler.postAtTime(tick, nextAt)
    }

    private val tick = object : Runnable {
        override fun run() {
            val c = clip ?: return
            if (!playing) return
            if (index + 1 < c.frames.size) {
                index++
                show()
                advance(c)
            } else if (c.loop && !onceMode) {
                index = 0
                show()
                advance(c)
            } else {
                finish()
            }
        }
    }

    /** 排下一帧；万一主线程被别的活卡住，不要把欠下的帧一口气补播出来。 */
    private fun advance(c: PetClip) {
        nextAt += c.stepMs
        val now = android.os.SystemClock.uptimeMillis()
        if (nextAt < now - c.stepMs) nextAt = now + c.stepMs
        handler.postAtTime(tick, nextAt)
    }

    private fun show() {
        val p = pack ?: return
        val name = clip?.frames?.getOrNull(index) ?: return
        val bmp: Bitmap? = store.frame(p, name)
        // 读不到这一帧就保持上一帧，绝不把整个桌宠藏掉（藏了就点不到了）
        if (bmp != null) image.setImageBitmap(bmp)
        // 顺手把下一帧解好（后台线程），主线程下一拍直接命中缓存
        val next = clip?.frames?.getOrNull(index + 1)
        if (next != null) {
            val key = "${p.id}/$next"
            if (!store.cached(key)) {
                Thread { store.frame(p, next) }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
            }
        }
    }

    companion object {
        const val MODE_NORMAL = "normal"
        const val MODE_BUSY = "busy"
        const val MODE_ERROR = "error"
    }
}
