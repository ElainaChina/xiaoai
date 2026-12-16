package com.iris.localai.pet

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.view.View
import android.widget.FrameLayout

/**
 * 屏幕上的宠物本体：一个只负责「按帧表换图」的 View。
 *
 * 省电三条（照 DSH Go 的宠物文档）：
 *  1. 待机只放当前这一帧，不预跑动画队列；
 *  2. 屏幕上看不见就不画（由 FloatingService 在贴边半隐时 stop）；
 *  3. 只在换帧那一刻重绘，不申请常驻 Choreographer。
 */
class PetView(context: Context, private val store: PetStore) : FrameLayout(context) {

    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = false
    }
    private val ticker = Handler(Looper.getMainLooper())

    private var pack: PetPack? = null
    private var state = PetState.IDLE
    private var frames: List<String> = emptyList()
    private var index = 0
    private var running = false
    private var intervalMs = 125L
    private var returnToIdle: Runnable? = null

    init {
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setBackgroundColor(0)
        // 命中区只算身体：交给父级（FloatingService）的触摸处理，这里不做额外判断
        isClickable = false
    }

    /** 绑定宠物包：立刻显示待机第一帧，其余帧在后台预热。 */
    fun bind(newPack: PetPack, sizePx: Int) {
        pack = newPack
        intervalMs = (1000 / newPack.fps.coerceIn(1, 24)).toLong()
        // 窗口大小由 FloatingService 的 WindowManager.LayoutParams 决定，这里只跟随；
        // 还没 addView 时 layoutParams 为 null，不能硬塞（会 NPE：Layout parameters cannot be null）
        layoutParams?.let { it.width = sizePx; it.height = sizePx }
        state = PetState.IDLE
        index = 0
        frames = newPack.frames(PetState.IDLE)
        showCurrent()
        // 后台把这只宠物的所有帧读进内存缓存，之后换帧不再碰磁盘
        Thread {
            newPack.states.values.flatten().forEach { store.frame(newPack, it) }
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        start()
    }

    fun setState(s: PetState) {
        val p = pack ?: return
        if (s == state) return
        state = s
        index = 0
        frames = p.frames(s)
        returnToIdle?.let { ticker.removeCallbacks(it); returnToIdle = null }
        showCurrent()
        // 完成 / 出错只播一遍（约 1.2 秒），然后回待机
        if (s == PetState.DONE || s == PetState.ERROR) {
            val back = Runnable {
                state = PetState.IDLE
                index = 0
                frames = p.frames(PetState.IDLE)
                showCurrent()
            }
            returnToIdle = back
            ticker.postDelayed(back, (frames.size.coerceAtLeast(1) * intervalMs * 1.6f).toLong().coerceIn(900L, 2600L))
        }
        start()
    }

    fun start() {
        if (running) return
        running = true
        ticker.removeCallbacks(tick)
        if (frames.size > 1) ticker.postDelayed(tick, intervalMs)
    }

    fun stop() {
        running = false
        ticker.removeCallbacks(tick)
    }

    fun release() {
        stop()
        returnToIdle?.let { ticker.removeCallbacks(it) }
        returnToIdle = null
        image.setImageDrawable(null)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (frames.size <= 1) { ticker.postDelayed(this, 500); return }
            index = (index + 1) % frames.size
            showCurrent()
            ticker.postDelayed(this, intervalMs)
        }
    }

    private fun showCurrent() {
        val p = pack ?: return
        val name = frames.getOrNull(index) ?: return
        val bmp: Bitmap? = store.frame(p, name)
        // 读不到这一帧就保持上一帧，绝不把整个桌宠藏掉（藏了就点不到了）
        if (bmp != null) image.setImageBitmap(bmp)
    }
}
