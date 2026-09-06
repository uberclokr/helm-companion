package com.xterra.helmcompanion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xterra.helmcompanion.alerts.AlertPrefs
import com.xterra.helmcompanion.alerts.AlertScheduler
import com.xterra.helmcompanion.alerts.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xterra.helmcompanion.net.*
import kotlinx.coroutines.delay
import com.xterra.helmcompanion.ui.theme.HelmColors
import com.xterra.helmcompanion.ui.theme.HelmTheme
import com.xterra.helmcompanion.ui.theme.HelmThemeState
import com.xterra.helmcompanion.ui.theme.ThemeMode

/**
 * Helm companion — a phone-side read view of the vehicle, over the WG VPN.
 * Baked default points at the head unit's WG address; editable + remembered.
 * Shares the head unit's "instrument glass" theme and card language.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("helm", Context.MODE_PRIVATE)
        val host0 = prefs.getString("host", DEFAULT_HOST) ?: DEFAULT_HOST
        val api = HelmApi(host0).also { it.start() }
        val rearFlip0 = prefs.getBoolean("rear_unmirror", true)
        val alerts0 = prefs.getBoolean(AlertPrefs.ENABLED, false)
        val soc0 = prefs.getInt(AlertPrefs.SOC, AlertPrefs.DEF_SOC)
        val tHi0 = prefs.getInt(AlertPrefs.TEMP_HI, AlertPrefs.DEF_HI)
        val tLo0 = prefs.getInt(AlertPrefs.TEMP_LO, AlertPrefs.DEF_LO)
        // Re-assert the schedule on launch so it survives reboots / updates.
        AlertScheduler.apply(applicationContext, alerts0)
        HelmThemeState.mode = ThemeMode.NIGHT   // phone default; toggle in-app
        setContent {
            HelmTheme {
                Dashboard(
                    api, host0, rearFlip0, alerts0, soc0, tHi0, tLo0,
                    onHost = { newHost ->
                        prefs.edit().putString("host", newHost).apply()
                        api.host = newHost
                    },
                    onRearFlip = { prefs.edit().putBoolean("rear_unmirror", it).apply() },
                    onAlerts = { en, soc, hi, lo ->
                        prefs.edit()
                            .putBoolean(AlertPrefs.ENABLED, en)
                            .putInt(AlertPrefs.SOC, soc)
                            .putInt(AlertPrefs.TEMP_HI, hi)
                            .putInt(AlertPrefs.TEMP_LO, lo)
                            .apply()
                        AlertScheduler.apply(applicationContext, en)
                    },
                )
            }
        }
    }
    companion object {
        // Pre-configured for this vehicle's WireGuard address.
        const val DEFAULT_HOST = "10.255.1.6"
    }
}

// Viofo live-source channels (mirror ViofoLocator on the head unit).
private const val CH_FRONT = 0
private const val CH_INTERIOR = 1
private const val CH_REAR = 2

@Composable
private fun Dashboard(
    api: HelmApi, host0: String, rearFlip0: Boolean,
    alerts0: Boolean, soc0: Int, tHi0: Int, tLo0: Int,
    onHost: (String) -> Unit, onRearFlip: (Boolean) -> Unit,
    onAlerts: (Boolean, Int, Int, Int) -> Unit,
) {
    val st by api.state.collectAsState()
    val s = st.snapshot
    // Rear is the default; matches the head unit's revert-to-rear behavior.
    var camCh by remember { mutableStateOf(CH_REAR) }
    var rearFlip by remember { mutableStateOf(rearFlip0) }
    var fullCam by remember { mutableStateOf(false) }
    // Channel lease lives here so it holds in both card and fullscreen modes:
    // refresh every 2 s while foreground; head unit reverts to rear ~5 s after
    // we background or leave.
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> foreground = true
                Lifecycle.Event.ON_PAUSE -> foreground = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(camCh, foreground) {
        if (!foreground) return@LaunchedEffect
        while (true) { api.selectCamera(camCh); delay(2_000) }
    }
    if (fullCam && s != null) {
        FullscreenCamera(api, camCh, rearFlip,
            onSelect = { camCh = it },
            onRearFlip = { rearFlip = it; onRearFlip(it) },
            onClose = { fullCam = false })
        return
    }
    Column(
        Modifier.fillMaxSize().background(HelmColors.Glass)
            .verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopBar(host0, st.online, onHost) { HelmThemeState.cycle() }
        if (s == null) {
            Text(if (st.online) "connecting…" else "head unit unreachable — on the VPN?",
                color = HelmColors.TextDim, modifier = Modifier.padding(top = 40.dp))
            return@Column
        }
        CameraCard(api, camCh, rearFlip,
            onSelect = { camCh = it },
            onRearFlip = { rearFlip = it; onRearFlip(it) },
            onExpand = { fullCam = true })
        PttButton({ api.host }, Modifier.fillMaxWidth())
        LocationCard(s.gps)
        NetCard(s.net)
        EcmCard(s.ecm)
        RangeFuelCard(s.energy)
        BatteryCard(s.battery)
        AlertCard({ api.host }, alerts0, soc0, tHi0, tLo0, onAlerts)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun TopBar(host: String, online: Boolean, onHost: (String) -> Unit, onTheme: () -> Unit) {
    var edit by remember { mutableStateOf(host) }
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("HELM", style = MaterialTheme.typography.titleMedium, color = HelmColors.Amber)
        Dot(online)
        BasicTextField(
            value = edit, onValueChange = { edit = it }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = HelmColors.Text),
            cursorBrush = SolidColor(HelmColors.Amber),
            modifier = Modifier.weight(1f)
                .background(HelmColors.Panel, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
        Pill("SET") { onHost(edit.trim()) }
        Pill("◐") { onTheme() }
    }
}

@Composable
private fun CameraCard(
    api: HelmApi, ch: Int, rearFlip: Boolean,
    onSelect: (Int) -> Unit, onRearFlip: (Boolean) -> Unit, onExpand: () -> Unit,
) {
    Card("CAMERA") {
        Box(Modifier.fillMaxWidth().height(200.dp)
            .clip(RoundedCornerShape(8.dp)).background(HelmColors.Glass)
            .clickable { onExpand() }) {
            // One relay URL; changing the channel switches the head unit's
            // single live source underneath it, so the stream need not reload.
            // Un-mirror the rear view here only — front/interior render raw.
            CameraView(api.camUrl(), mirror = ch == CH_REAR && rearFlip)
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(HelmColors.Glass.copy(alpha = 0.7f))
                .padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text("⛶", color = HelmColors.Amber,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CamChip("FRONT", ch == CH_FRONT) { onSelect(CH_FRONT) }
            CamChip("INT", ch == CH_INTERIOR) { onSelect(CH_INTERIOR) }
            CamChip("REAR", ch == CH_REAR) { onSelect(CH_REAR) }
            // Flip is only meaningful for the rear cam; hide it otherwise.
            if (ch == CH_REAR) {
                Spacer(Modifier.weight(1f))
                CamChip("FLIP", rearFlip) { onRearFlip(!rearFlip) }
            }
        }
    }
}

/**
 * Fullscreen live view: the same single relay player, edge to edge, with the
 * camera chips, rear flip, PTT and close overlaid along the bottom. System
 * bars hide while it's up; back gesture or ✕ returns to the dashboard.
 */
@Composable
private fun FullscreenCamera(
    api: HelmApi, ch: Int, rearFlip: Boolean,
    onSelect: (Int) -> Unit, onRearFlip: (Boolean) -> Unit, onClose: () -> Unit,
) {
    androidx.activity.compose.BackHandler { onClose() }
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        val win = (view.context as? android.app.Activity)?.window
        val ctl = win?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        ctl?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        ctl?.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose { ctl?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    Box(Modifier.fillMaxSize().background(HelmColors.Glass)) {
        CameraView(api.camUrl(), mirror = ch == CH_REAR && rearFlip)
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(HelmColors.Glass.copy(alpha = 0.6f)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CamChip("FRONT", ch == CH_FRONT) { onSelect(CH_FRONT) }
            CamChip("INT", ch == CH_INTERIOR) { onSelect(CH_INTERIOR) }
            CamChip("REAR", ch == CH_REAR) { onSelect(CH_REAR) }
            if (ch == CH_REAR) CamChip("FLIP", rearFlip) { onRearFlip(!rearFlip) }
            PttButton({ api.host }, compact = true)
            CamChip("✕", false) { onClose() }
        }
    }
}

@Composable
private fun CamChip(label: String, active: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(8.dp))
        .background(if (active) HelmColors.Amber else HelmColors.Panel)
        .border(1.dp, HelmColors.Amber, RoundedCornerShape(8.dp))
        .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 8.dp)) {
    Text(label, style = MaterialTheme.typography.labelSmall,
        color = if (active) HelmColors.Glass else HelmColors.Amber)
}

@Composable
private fun LocationCard(g: Gps?) = Card("LOCATION") {
    if (g == null || !g.fix) { Muted("no GPS fix"); return@Card }
    Box(Modifier.fillMaxWidth().height(190.dp)
        .clip(RoundedCornerShape(8.dp)).background(HelmColors.Glass)) {
        VehicleMap(g.lat, g.lon, Modifier.fillMaxSize())
    }
    Spacer(Modifier.height(8.dp))
    Field("POSITION", "%.5f, %.5f".format(g.lat, g.lon))
    Field("FIX", "${if (g.fixDim == 3) "3D" else "2D"} · ${g.sats} sats · hdop ${"%.1f".format(g.hdop)}")
    Field("ALTITUDE", "%.0f m".format(g.altM))
    Field("SPEED", "%.0f mph".format(g.speedMps * 2.23694f))
    Field("HEADING", "%.0f°".format(g.courseDeg))
}

@Composable
private fun NetCard(n: Net?) = Card("NETWORK") {
    if (n == null) { Muted("—"); return@Card }
    Field("STARLINK", n.dish?.let {
        "up ${it.uptimeS / 3600}h · ${it.latencyMs?.let { l -> "%.0f ms".format(l) } ?: "—"} · " +
            "${"%.2f".format(it.obstructedPct ?: 0f)}% obstr"
    } ?: "unreachable", alert = n.dish?.currentlyObstructed == true)
    // Data used this billing cycle (locally integrated from the dish).
    run {
        val usedGb = n.usageBytes / 1e9
        Field("DATA USED", n.usageCapGb?.let {
            "%.1f / %.0f GB · %.0f%%".format(usedGb, it, (usedGb / it * 100).coerceAtMost(999.0))
        } ?: "%.1f GB".format(usedGb),
            alert = n.usageCapGb?.let { usedGb >= it } == true)
    }
    Field("THROUGHPUT", n.dish?.let {
        "↓ ${"%.1f".format(it.downMbps ?: 0f)}  ↑ ${"%.1f".format(it.upMbps ?: 0f)} Mbps"
    } ?: "—")
    Field("STA", n.staSsid?.let { "$it  ${n.staRssi ?: "?"} dBm" } ?: "disconnected",
        alert = n.staSsid == null)
    Field("HOTSPOT", if (n.apUp) "up · ${n.apClients} client(s)" else "down", alert = !n.apUp)
    Field("WIREGUARD", n.wgMs?.let { "$it ms" } ?: if (n.wgReachable) "up" else "down",
        alert = !n.wgReachable)
    Field("INTERNET", n.inetMs?.let { "$it ms" } ?: "no reply", alert = n.inetMs == null)
}

@Composable
private fun EcmCard(e: Ecm?) = Card("ENGINE (ECM)") {
    if (e == null || !e.connected) { Muted("engine off / ECU asleep"); return@Card }
    Field("RPM", "${e.rpm}")
    Field("SPEED", "${(e.speedKmh * 0.6214).toInt()} mph")
    e.coolantC?.let { Field("COOLANT", "$it °C", alert = it > 105) }
    e.starterV?.let { Field("STARTER BATT", "%.1f V".format(it), alert = it < 11.8f) }
    e.fuelPct?.let { Field("FUEL", "${it.toInt()}%", alert = it < 12f) }
    e.avgMpg?.let { Field("AVG MPG", "%.1f".format(it)) }
    if (e.dtcCount > 0 || e.milOn)
        Field("DTC", (if (e.milOn) "⚠ MIL · " else "") + e.dtcCodes.joinToString(" "),
            alert = true)
    else Field("DTC", "OK")
    if (e.reverse) Field("GEAR", "REVERSE", alert = true)
}

@Composable
private fun RangeFuelCard(e: Energy?) = Card("RANGE & FUEL") {
    if (e == null) { Muted("—"); return@Card }
    // Reserve warning first — the "you may be walking" call.
    if (e.reserveShort && e.nearestFuelMi != null && e.rangeMi != null)
        Field("⚠ RESERVE", "nearest fuel %.0f mi > range %.0f mi"
            .format(e.nearestFuelMi, e.rangeMi), alert = true)
    Field("RANGE", e.rangeMi?.let { "%.0f mi".format(it) } ?: "—",
        alert = e.rangeMi != null && e.rangeMi < 40f)
    Field("↺ TURNAROUND", e.roundTripMi?.let { "%.0f mi".format(it) } ?: "—")
    Field("FUEL", e.fuelGal?.let { "%.1f gal".format(it) } ?: "—")
    e.idleHours?.let { Field("IDLE ENDURANCE", "%.0f h".format(it)) }
    when (e.charge) {
        "CHARGING" -> Field("CHARGE", "charging")
        "WEAK" -> Field("CHARGE", "weak charge", alert = true)
        "NOT_CHARGING" -> Field("CHARGE", "NOT CHARGING", alert = true)
    }
}

@Composable
private fun BatteryCard(b: Battery?) = Card("HOUSE BATTERY · LiFePO4") {
    if (b == null || !b.connected) { Muted("BLE link down"); return@Card }
    val soc = HelmColors.run { when { b.socPct < 20 -> Alert; b.charging -> Ok; else -> Amber } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${b.socPct}%", style = MaterialTheme.typography.headlineMedium, color = soc)
        Spacer(Modifier.width(12.dp))
        Text(if (b.charging) "CHARGING" else "DISCHARGING",
            style = MaterialTheme.typography.labelSmall, color = HelmColors.TextDim)
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
        .background(HelmColors.PanelEdge)) {
        Box(Modifier.fillMaxWidth(b.socPct / 100f).fillMaxHeight()
            .clip(RoundedCornerShape(4.dp)).background(soc))
    }
    Spacer(Modifier.height(8.dp))
    Field("VOLTS", "%.2f V".format(b.volts))
    Field("CURRENT", "%+.1f A  (%+.0f W)".format(b.amps, b.watts))
    b.tempC?.let { Field("PACK TEMP", "%.0f °C".format(it), alert = it > 45f || it < 0f) }
    b.hoursRemaining?.let {
        Field(if (b.charging) "TO FULL" else "TO EMPTY", "%.1f h".format(it))
    }
}

/**
 * Background-alert settings. Master toggle + editable thresholds; a WorkManager
 * job polls the status API ~every 15 min and notifies on a crossing even when
 * the app is closed (needs the phone on WG). Enabling requests POST_NOTIFICATIONS
 * on Android 13+. Every change is pushed straight to prefs via [onChange].
 */
@Composable
private fun AlertCard(
    hostProvider: () -> String,
    enabled0: Boolean, soc0: Int, hi0: Int, lo0: Int,
    onChange: (Boolean, Int, Int, Int) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(enabled0) }
    var soc by remember { mutableStateOf(soc0) }
    var hi by remember { mutableStateOf(hi0) }
    var lo by remember { mutableStateOf(lo0) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { /* proceed regardless */ }
    fun push() = onChange(enabled, soc, hi, lo)

    Card("ALERTS") {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CamChip(if (enabled) "ON" else "OFF", enabled) {
                enabled = !enabled
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                push()
            }
            Text(if (enabled) "background check ~every 15 min" else "off",
                style = MaterialTheme.typography.labelSmall,
                color = HelmColors.TextDim, modifier = Modifier.weight(1f))
            // Fires a notification now against the live snapshot — confirms the
            // channel + permission + delivery path end to end (also asks for the
            // notification permission if it hasn't been granted yet).
            Pill("TEST") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                scope.launch {
                    val s = withContext(Dispatchers.IO) {
                        runCatching { HelmApi.fetchOnce(hostProvider()) }.getOrNull()
                    }
                    val b = s?.battery
                    val msg = if (b != null && b.connected)
                        "battery ${b.socPct}%" + (b.tempC?.let { " · pack %.0f °C".format(it) } ?: "") +
                            " · delivery OK"
                    else "head unit unreachable — check the VPN"
                    Notifier.post(ctx, 99, "Helm alerts test", msg)
                }
            }
        }
        if (enabled) {
            Stepper("BATTERY SOC ≤", "$soc%",
                { soc = (soc - 1).coerceAtLeast(1); push() },
                { soc = (soc + 1).coerceAtMost(100); push() })
            Stepper("PACK TEMP ≥", "$hi °C", { hi -= 1; push() }, { hi += 1; push() })
            Stepper("PACK TEMP ≤", "$lo °C", { lo -= 1; push() }, { lo += 1; push() })
            Text("Fires when the house battery drops to/below the SOC, or pack " +
                "temperature leaves the $lo–$hi °C band. Needs the phone on the VPN.",
                style = MaterialTheme.typography.labelSmall, color = HelmColors.TextDim)
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, dec: () -> Unit, inc: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = HelmColors.TextDim,
            modifier = Modifier.width(120.dp))
        Pill("−", dec)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = HelmColors.Cyan,
            modifier = Modifier.padding(horizontal = 12.dp).width(52.dp))
        Pill("+", inc)
    }
}

// ── shared card / field language (mirrors the head unit) ────────────────

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(HelmColors.Panel)
            .border(1.dp, HelmColors.PanelEdge, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = HelmColors.Amber)
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun Field(label: String, value: String, alert: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = HelmColors.TextDim,
            modifier = Modifier.width(130.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium,
            color = if (alert) HelmColors.Alert else HelmColors.Cyan)
    }
}

@Composable
private fun Muted(t: String) =
    Text(t, style = MaterialTheme.typography.bodyMedium, color = HelmColors.TextDim)

@Composable
private fun Dot(ok: Boolean) = Box(
    Modifier.size(9.dp).clip(RoundedCornerShape(50))
        .background(if (ok) HelmColors.Ok else HelmColors.Alert))

@Composable
private fun Pill(text: String, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(8.dp)).background(HelmColors.Panel)
        .border(1.dp, HelmColors.Amber, RoundedCornerShape(8.dp))
        .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = HelmColors.Amber)
}
