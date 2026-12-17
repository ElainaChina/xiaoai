package com.iris.localai.pet

/**
 * 桌宠视图的统一脸面：悬浮窗只认这几个动作，不关心底下是「帧序列」还是「Live2D」。
 *
 * [PetPlayer] 是帧包实现，[L2dPlayer] 是 WebView + Cubism 实现；两边都能被拖动、点、摸、
 * 叫去睡觉。悬浮窗里所有 `as? PetFace` 的调用都靠这一层，换渲染内核不用改交互代码。
 */
interface PetFace {
    val isSleeping: Boolean

    /** 摸头（上半部分那个位置）。 */
    fun stroke()

    /** 戳一下（下半部分）。 */
    fun tapped()

    fun setSleeping(on: Boolean)

    /** 小艾在生成：Live2D 不管，帧包会换成「思考」那一档。 */
    fun setBusy(b: Boolean)

    /** 该碎碎念了：由外面弹气泡，这里只决定动作。 */
    fun whisper()

    fun setDragging(on: Boolean)

    /** 自己飘一段路；Live2D 不实现，直接忽略。 */
    fun setRoaming(on: Boolean)

    fun resume()

    fun pause()

    fun failed()

    fun release()

    var onSay: ((String) -> Unit)?
    var onRoam: (() -> Unit)?
}
