package com.xterra.helmcompanion

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer

/**
 * Plays the head unit's RTSP relay. Forces RTSP-over-TCP: the relay is a
 * single TCP proxy hop, so interleaved transport keeps the whole session on
 * that one connection. Moderate caching — this rides the VPN over Starlink,
 * so stability beats the sub-second latency the head unit's local view gets.
 */
@Composable
fun CameraView(url: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val libVlc = remember {
        LibVLC(ctx, arrayListOf("--rtsp-tcp", "--network-caching=800",
            "--no-audio", "--drop-late-frames", "--skip-frames"))
    }
    val player = remember { MediaPlayer(libVlc) }
    key(url) {
        AndroidView(modifier = modifier.fillMaxSize(), factory = { c ->
            SurfaceView(c).also { sv ->
                sv.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {
                        player.vlcVout.setVideoView(sv)
                        player.vlcVout.attachViews()
                        player.media = Media(libVlc, Uri.parse(url)).apply {
                            setHWDecoderEnabled(true, false)
                        }
                        player.play()
                    }
                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                        player.vlcVout.setWindowSize(w, ht)
                    }
                    override fun surfaceDestroyed(h: SurfaceHolder) {
                        player.stop(); player.vlcVout.detachViews()
                    }
                })
            }
        })
    }
    DisposableEffect(Unit) { onDispose { player.release(); libVlc.release() } }
}
