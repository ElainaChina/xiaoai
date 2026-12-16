package com.iris.localai.pet

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * 屏幕上的桌宠本体：按「片段」播动画，播完就歇一会儿再掷骰子决定下一段。
 *
 * 这套节奏是照 dsh-pet 的做法来的，也是「看起来太频繁」的解药：
 *  1. 一段动画只播一遍，播完回待机；
 *  2. 待机是慢呼吸（10 秒的长片段），不是 1 秒一循环的鬼畜；
 *  3. 每隔几秒掷一次骰子：绝大多数时候抽一个随机小动作，偶尔只是待机或转身；
 *  4. 同一段不连着抽两次，避免同一动作反复播。
 *
 * 另外它还兼着状态灯：忙的时候播「工作」，答完播一次「成功」，出错播「垂头」。
 * 不做养成、不主动聊天；碎碎念由外面的定时器喂台词，这里只负责播对应的动作。
 */
class PetPlayer(context: Context, private val store: PetStore) : FrameLayout(context) {

    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }
    private val handler = Handler(Looper.getMainLooper())

    var pack: PetPack? = null
        private set
    private var baseSize = 0

    private var clip: PetClip? = null
    private var current = ""
    private var index = 0
    private var playing = false
    private var onEnd: (() -> Unit)? = null

    private var busy = false
    private var sleeping = false
    private var dragging = false
    private var paused = false

    /** 播碎碎念 / 状态台词时回调给外面弹气泡。 */
    var onSay: ((String) -> Unit)? = null

    init {
        addView(image)
        isClickable = false
        alpha = 1f
    }

    // ---------------------------------------------------------------- 绑定与生命周期

    fun bind(newPack: PetPack, sizePx: Int) {
        pack = newPack
        baseSize = sizePx
        // 窗口大小由 FloatingService 的 WindowManager.LayoutParams 决定，这里只跟随；
        // 还没 addView 时 layoutParams 为 null，不能硬塞（会 NPE：Layout parameters cannot be null）
        layoutParams?.let { it.width = sizePx; it.height = sizePx }
        preload(newPack.idleClip)
        idle()
    }

    /** 贴边半隐时停表（省电），回来再继续。 */
    fun pause() {
        paused = true
        playing = false
        handler.removeCallbacksAndMessages(null)
    }

    fun resume() {
        if (!paused) return
        paused = false
        if (sleeping) sleepLoop() else idle()
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        playing = false
        clip = null
        image.setImageDrawable(null)
        onSay = null
    }

    // ---------------------------------------------------------------- 对外状态

    /** 小艾在忙 / 忙完了。 */
    fun setBusy(b: Boolean) {
        if (busy == b) return
        busy = b
        if (paused || sleeping || dragging) return
        if (b) {
            playWork("working") { looping ->
                if (!looping) idle()
            }
            sayStatus("working")
        } else {
            val ok = pack?.workStatus?.get("success")
            if (ok != null) {
                sayStatus("success")
                play(ok) { idle() }
            } else idle()
        }
    }

    /** 出错：垂头叹气一下，然后回待机。 */
    fun failed() {
        if (paused || sleeping) return
        sayStatus("error")
        val err = pack?.workStatus?.get("error")
        if (err != null) play(err) { idle() } else idle()
    }

    /** 被点了一下：随机一个点击回应。 */
    fun tapped() {
        if (paused) return
        if (sleeping) {
            setSleeping(false)
            return
        }
        val name = pack?.pick("clicks", current) ?: return
        play(name) { idle() }
    }

    /** 被按住 / 悬空拖拽中。 */
    fun setDragging(on: Boolean) {
        if (dragging == on) return
        dragging = on
        if (paused) return
        if (on) {
            val name = pack?.pick("drag")
            if (name != null) {
                val c = pack?.clip(name) ?: return
                clip = c; current = name; index = 0; playing = true; onEnd = null
                handler.removeCallbacks(tick)
                show()
                if (c.frames.size > 1) handler.postDelayed(tick, c.stepMs)
            }
        } else {
            idle()
        }
    }

    /** 撞到屏幕边 / 落地时的反应。 */
    fun impact() {
        if (paused || sleeping) return
        val name = pack?.pick("impacts") ?: return
        play(name) { idle() }
    }

    /** 碎碎念：播一段 + 冒一句话。 */
    fun whisper() {
        if (paused || sleeping) return
        val line = pack?.whisperLines?.takeIf { it.isNotEmpty() }?.random()
        val name = pack?.pick("whisper")
        if (line != null) onSay?.invoke(line)
        if (name != null) play(name) { idle() } else idle()
    }

    /** 睡 / 醒。 */
    fun setSleeping(on: Boolean) {
        if (sleeping == on) return
        sleeping = on
        if (paused) return
        if (on) {
            handler.removeCallbacks(roll)
            val start = pack?.sleep?.get("start")
            if (start != null) play(start) { sleepLoop() } else sleepLoop()
        } else {
            handler.removeCallbacks(roll)
            val end = pack?.sleep?.get("end")
            if (end != null) play(end) { idle() } else idle()
        }
    }

    val isSleeping: Boolean get() = sleeping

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

    private fun playWork(state: String, after: (Boolean) -> Unit) {
        val name = pack?.workStatus?.get(state)
        if (name == null) { after(false); return }
        val c = pack?.clip(name) ?: run { after(false); return }
        preload(name)
        clip = c; current = name; index = 0; playing = true; onEnd = { after(true) }
        handler.removeCallbacks(tick)
        show()
        if (c.frames.size > 1) handler.postDelayed(tick, c.stepMs) else after(true)
    }

    private fun sleepLoop() {
        val name = pack?.sleep?.get("loop") ?: pack?.idleClip
        if (name == null) return
        val c = pack?.clip(name) ?: return
        preload(name)
        clip = c; current = name; index = 0; playing = true; onEnd = null
        handler.removeCallbacks(tick)
        show()
        if (c.frames.size > 1) handler.postDelayed(tick, c.stepMs)
    }

    private fun play(name: String, after: (() -> Unit)?) {
        val c = pack?.clip(name)
        if (c == null) { after?.invoke(); return }
        preload(name)
        clip = c
        current = name
        index = 0
        playing = true
        onEnd = after
        handler.removeCallbacks(tick)
        show()
        if (c.frames.size > 1) handler.postDelayed(tick, c.stepMs)
        else handler.postDelayed({ finish() }, c.ms.toLong().coerceAtLeast(300))
    }

    private fun finish() {
        playing = false
        val cb = onEnd
        onEnd = null
        if (cb != null) cb() else idle()
    }

    /** 回待机：播慢呼吸，并安排下一次掷骰。 */
    private fun idle() {
        if (paused) return
        if (sleeping) { sleepLoop(); return }
        if (busy) {
            val working = pack?.workStatus?.get("working")
            if (working != null) { play(working, null); return }
        }
        val name = pack?.idleClip ?: return
        val c = pack?.clip(name) ?: return
        clip = c; current = name; index = 0; playing = true; onEnd = { idle() }
        handler.removeCallbacks(tick)
        show()
        if (c.frames.size > 1) handler.postDelayed(tick, c.stepMs)
        scheduleRoll()
    }

    private val roll = object : Runnable {
        override fun run() {
            if (paused || sleeping || busy || dragging) return
            val p = pack ?: return
            // 只有在待机时才掷骰：别在碎碎念 / 点击回应的半途插一段新的
            if (current != p.idleClip) return
            val wIdle = p.weight("idle", 10)
            val wTurn = p.weight("turn", 5)
            val wRandom = p.weight("random", 85)
            val total = (wIdle + wTurn + wRandom).coerceAtLeast(1)
            val r = (Math.random() * total).toInt()
            when {
                r < wIdle -> scheduleRoll()
                r < wIdle + wTurn -> {
                    val name = p.pick("turn", current)
                    if (name != null) play(name) { idle() } else scheduleRoll()
                }
                else -> {
                    val name = p.pick("random", current)
                    if (name != null) play(name) { idle() } else scheduleRoll()
                }
            }
        }
    }

    private fun scheduleRoll() {
        handler.removeCallbacks(roll)
        // 4–11 秒看一眼：既不会隔两秒就动，也不至于半分钟像死了一样
        handler.postDelayed(roll, 4_000L + (Math.random() * 7_000).toLong())
    }

    private val tick = object : Runnable {
        override fun run() {
            val c = clip ?: return
            if (!playing) return
            if (index + 1 < c.frames.size) {
                index++
                show()
                handler.postDelayed(this, c.stepMs)
            } else if (c.loop) {
                index = 0
                show()
                handler.postDelayed(this, c.stepMs)
            } else {
                finish()
            }
        }
    }

    private fun show() {
        val p = pack ?: return
        val name = clip?.frames?.getOrNull(index) ?: return
        val bmp: Bitmap? = store.frame(p, name)
        // 读不到这一帧就保持上一帧，绝不把整个桌宠藏掉（藏了就点不到了）
        if (bmp != null) image.setImageBitmap(bmp)
    }
}
