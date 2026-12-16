package com.iris.localai.pet

/**
 * 桌宠安装的全局入口：智能体的 install_pet 工具读 [store]，
 * 装完调 [onInstalled] 让正在跑的悬浮窗换形象（AppContainer 里接上）。
 */
object PetInstall {
    @Volatile var store: PetStore? = null

    /** 装好一只新宠物后要刷新悬浮窗（由 AppContainer 注入）。 */
    @Volatile var onInstalled: (() -> Unit)? = null
}
