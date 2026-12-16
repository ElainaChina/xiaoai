package com.iris.localai.ui.splash

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.iris.localai.R

/**
 * 小艾 startup intro: full-screen playback of `res/raw/splash_intro.mp4`, then hand over to the app.
 *
 * - muted (a startup sound on every launch is intrusive; flip [MUTED] to change)
 * - tap anywhere or wait for the clip to end; playback errors also finish immediately so a
 *   broken/unsupported clip can never trap the user on a black screen
 * - `reduceMotion` users never get here: MainActivity keeps its `!reduceMotion` guard
 */
private const val MUTED = true

@Composable
fun XiaoaiSplash(onFinished: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val finished = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    fun done() {
        // completion / error / tap can race; onFinished must run exactly once
        if (finished.compareAndSet(false, true)) onFinished()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = interaction, indication = null) { done() },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(Uri.parse("android.resource://${ctx.packageName}/${R.raw.splash_intro}"))
                    setOnPreparedListener { mp ->
                        mp.isLooping = false
                        if (MUTED) mp.setVolume(0f, 0f)
                        start()
                    }
                    setOnCompletionListener { done() }
                    setOnErrorListener { _, _, _ ->
                        done()
                        true
                    }
                }
            },
        )
        Text(
            "点击跳过",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .safeDrawingPadding()
                .padding(end = 20.dp, bottom = 28.dp),
        )
    }
}
