package com.iris.localai.pet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 舞台（WebView 里的 stage.js）把最后一轮自检结果打到控制台，
 * [L2dPlayer] 捡出来放这里，形象页直接显示——出问题时截图就能定位，不用猜。
 */
object L2dDebug {
    var line by mutableStateOf("")
}
