package com.iris.localai.data

/**
 * 1.0.2-xiaoai：小艾不再展示「更新历史」（上游 3.6.1–3.6.4 的日志属别人的产品），
 * 原 [UpdateNotes] 的发行说明数据与页面已整份删除。
 *
 * 这里只保留上游单测还在调用的几个纯函数（版本号归一 / 是否需要提示），
 * 数据源恒为空，因此不会在任何界面出现内容；应用代码已不再引用本对象
 * （开屏调度搬到了 ui/splash/SplashGate.shouldPlay）。
 */
object UpdateNotes {
    enum class Tag { FEATURE, EXPERIMENTAL, FIX }

    data class Item(val tag: Tag, val text: String, val res: Int = 0)

    data class Release(val version: String, val items: List<Item> = emptyList()) {
        fun of(tag: Tag): List<Item> = items.filter { it.tag == tag }
    }

    /** 小艾没有发行说明可列。 */
    val RELEASES: List<Release> = emptyList()

    fun strip(version: String): String = version
        .removeSuffix("-full").removeSuffix("-lite").removeSuffix("-slim").trim()

    fun find(version: String): Release? {
        val v = strip(version)
        return RELEASES.firstOrNull { it.version == v }
    }

    fun shouldShow(welcomeAccepted: Boolean, tourDone: Boolean, seen: String, current: String): Boolean = false
}
