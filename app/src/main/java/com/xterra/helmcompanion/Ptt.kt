package com.xterra.helmcompanion

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.xterra.helmcompanion.ui.theme.HelmColors
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Push-to-talk uplink: hold the button, phone mic streams raw 16 kHz mono
 * 16-bit PCM over a plain socket to the head unit's `POST /api/ptt`, and the
 * truck's speakers play it live (music ducks, restores on release). Raw
 * socket rather than HttpURLConnection so nothing chunks or buffers the
 * stream — release-to-silence is immediate.
 */
private class PttStreamer(private val host: String) {
    @Volatile private var active = false
    private var sock: Socket? = null
    private var rec: AudioRecord? = null

    @SuppressLint("MissingPermission")   // caller gates on RECORD_AUDIO
    fun start(onEnd: (String?) -> Unit) {
        active = true
        thread(name = "ptt") {
            var err: String? = null
            try {
                val s = Socket().also { sock = it }
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, 8080), 3000)
                val out = s.getOutputStream()
                out.write(("POST /api/ptt HTTP/1.1\r\nHost: $host\r\n" +
                    "X-Helm-Token: ${BuildConfig.API_TOKEN}\r\n" +
                    "Content-Type: application/octet-stream\r\n\r\n").toByteArray())
                val minBuf = AudioRecord.getMinBufferSize(16_000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    16_000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, minBuf * 2).also { rec = it }
                r.startRecording()
                val buf = ByteArray(1600)            // 50 ms
                while (active) {
                    val n = r.read(buf, 0, buf.size)
                    if (n > 0) out.write(buf, 0, n)
                }
                runCatching { out.flush() }          // socket may already be down; fine
            } catch (e: Exception) {
                // Only a MID-STREAM failure is an error. On release, stop()
                // may close the socket under a blocked write — that teardown
                // exception is the normal end of a successful talk.
                if (active) {
                    Log.w("HelmCompanion", "ptt failed", e)
                    err = e.message ?: "connection failed"
                }
            } finally {
                runCatching { rec?.stop(); rec?.release() }; rec = null
                runCatching { sock?.close() }; sock = null
                onEnd(err)
            }
        }
    }

    fun stop() {
        active = false                               // writer exits within ~50 ms
        // Failsafe: break a write/connect that's actually stuck.
        thread(name = "ptt-close") { Thread.sleep(400); runCatching { sock?.close() } }
    }
}

/** Hold-to-talk button. [compact] renders the fullscreen-overlay variant. */
@Composable
fun PttButton(host: () -> String, modifier: Modifier = Modifier, compact: Boolean = false) {
    val ctx = LocalContext.current
    var live by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var havePerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED)
    }
    val askPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { havePerm = it }
    val streamer = remember { mutableStateOf<PttStreamer?>(null) }

    Box(
        modifier
            .clip(RoundedCornerShape(if (compact) 10.dp else 14.dp))
            .background(if (live) HelmColors.Alert else HelmColors.Panel)
            .border(2.dp, if (live) HelmColors.Alert else HelmColors.Amber,
                RoundedCornerShape(if (compact) 10.dp else 14.dp))
            .pointerInput(havePerm) {
                detectTapGestures(onPress = {
                    if (!havePerm) { askPerm.launch(Manifest.permission.RECORD_AUDIO); return@detectTapGestures }
                    error = null; live = true
                    val s = PttStreamer(host()).also { streamer.value = it }
                    s.start { err -> live = false; error = err }
                    try { awaitRelease() } finally { s.stop(); live = false }
                })
            }
            .padding(horizontal = if (compact) 18.dp else 24.dp,
                vertical = if (compact) 12.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when {
                !havePerm -> "🎙 PTT — tap to allow mic"
                live -> "● LIVE — release to stop"
                error != null -> "🎙 PTT — ${error}"
                else -> "🎙 HOLD TO TALK"
            },
            style = MaterialTheme.typography.labelSmall,
            color = when {
                live -> HelmColors.Glass
                error != null -> HelmColors.Alert
                else -> HelmColors.Amber
            },
        )
    }
}
