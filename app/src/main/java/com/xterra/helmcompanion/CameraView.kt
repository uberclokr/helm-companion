package com.xterra.helmcompanion

import android.graphics.SurfaceTexture
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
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
 *
 * [mirror] flips horizontally (rear-view sense) via a TextureView with
 * scaleX = -1 — the same technique the head unit's RtspView uses; a
 * SurfaceView can't, its buffer bypasses View transforms. The head unit
 * mirrors the rear cam for the driver but sends the raw stream over the
 * relay, so the companion decides its own orientation independently.
 */
@Composable
fun CameraView(url: String, mirror: Boolean = false, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val libVlc = remember {
        LibVLC(ctx, arrayListOf("--rtsp-tcp", "--network-caching=800",
            "--no-audio", "--drop-late-frames", "--skip-frames"))
    }
    val player = remember { MediaPlayer(libVlc) }
    fun start() {
        player.media = Media(libVlc, Uri.parse(url)).apply {
            setHWDecoderEnabled(true, false)
        }
        player.play()
    }
    // Recreate the view on url or mirror change (TextureView vs SurfaceView).
    key(url, mirror) {
        AndroidView(modifier = modifier.fillMaxSize(), factory = { c ->
            if (mirror) TextureView(c).also { tv ->
                tv.scaleX = -1f
                tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        player.vlcVout.setVideoView(tv)
                        player.vlcVout.attachViews()
                        player.vlcVout.setWindowSize(w, h)
                        start()
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) =
                        player.vlcVout.setWindowSize(w, h)
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        player.stop(); player.vlcVout.detachViews(); return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            } else SurfaceView(c).also { sv ->
                sv.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {
                        player.vlcVout.setVideoView(sv)
                        player.vlcVout.attachViews()
                        start()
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
