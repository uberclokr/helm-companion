package com.xterra.helmcompanion.net

import com.google.gson.Gson
import com.xterra.helmcompanion.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * Polls the head unit's status API over the WG VPN and exposes the latest
 * snapshot. The whole companion is a thin read view of this one endpoint —
 * every screen binds to [state]. Field names mirror ApiServer.snapshot on
 * the head unit exactly.
 */
class HelmApi(var host: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(ApiState())
    val state: StateFlow<ApiState> = _state

    fun start() = scope.launch {
        while (isActive) {
            _state.value = runCatching { ApiState(snapshot = fetchOnce(host), online = true) }
                .getOrElse { ApiState(online = false, error = it.message) }
            delay(1500)
        }
    }

    companion object {
        /**
         * One blocking GET of the status snapshot. Shared by the live poll loop
         * and the background alert worker (which has no HelmApi instance and no
         * StateFlow). Throws on any transport/parse failure; callers wrap it.
         */
        fun fetchOnce(host: String): Snapshot {
            val c = URL("http://$host:8080/api/status").openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 5000
            c.setRequestProperty("Connection", "close")
            c.setRequestProperty("X-Helm-Token", BuildConfig.API_TOKEN)
            val json = c.inputStream.bufferedReader().use { it.readText() }
            return Gson().fromJson(json, Snapshot::class.java)
        }
    }

    /** rtsp URL for the head unit's camera relay. */
    fun camUrl() = "rtsp://$host:8554/live"

    /**
     * Ask the head unit to put channel [ch] on the single live source
     * (0=front 1=interior 2=rear). Also serves as the lease keepalive — the
     * head unit reverts to rear ~5 s after these calls stop. Fire-and-forget.
     */
    fun selectCamera(ch: Int) {
        scope.launch {
            runCatching {
                val c = URL("http://$host:8080/api/cam/channel?ch=$ch")
                    .openConnection() as HttpURLConnection
                c.connectTimeout = 3000; c.readTimeout = 3000
                c.setRequestProperty("Connection", "close")
                c.setRequestProperty("X-Helm-Token", BuildConfig.API_TOKEN)
                c.inputStream.bufferedReader().use { it.readText() }
            }
        }
    }
}

data class ApiState(
    val snapshot: Snapshot? = null,
    val online: Boolean = false,
    val error: String? = null,
)

data class Snapshot(
    val time: Long = 0,
    val gps: Gps? = null,
    val ecm: Ecm? = null,
    val energy: Energy? = null,
    val battery: Battery? = null,
    val net: Net? = null,
    val tilt: Tilt? = null,
    val cam: Cam? = null,
)

/** Derived range/fuel/charge (mirrors ApiServer's "energy" block). */
data class Energy(
    val rangeMi: Float? = null,        // drivable range, reserve held
    val roundTripMi: Float? = null,    // turnaround radius (there and back)
    val fuelGal: Float? = null,
    val fuelFlowGph: Float? = null,
    val idleHours: Float? = null,      // idle endurance (generator)
    val charge: String? = null,        // OFFLINE/ENGINE_OFF/CHARGING/WEAK/NOT_CHARGING
    val nearestFuelMi: Float? = null,
    val reserveShort: Boolean = false, // range no longer reaches fuel/base
)

data class Gps(
    val fix: Boolean = false, val fixDim: Int = 0, val sats: Int = 0,
    val hdop: Float = 0f, val lat: Double = 0.0, val lon: Double = 0.0,
    val altM: Double = 0.0, val speedMps: Float = 0f, val courseDeg: Float = 0f,
)

data class Ecm(
    val connected: Boolean = false, val rpm: Int = 0, val speedKmh: Int = 0,
    val coolantC: Int? = null, val intakeC: Int? = null, val fuelPct: Float? = null,
    val starterV: Float? = null, val instantMpg: Float? = null, val avgMpg: Float? = null,
    val dtcCount: Int = 0, val milOn: Boolean = false, val dtcCodes: List<String> = emptyList(),
    val reverse: Boolean = false,
    // Door state off BCM 0x60D; bcmByte0 is the raw byte for bit-mapping.
    val doorOpen: Boolean = false, val bcmByte0: Int? = null,
)

data class Battery(
    val connected: Boolean = false, val socPct: Int = 0, val volts: Float = 0f,
    val amps: Float = 0f, val watts: Float = 0f, val remainingAh: Float = 0f,
    val capacityAh: Float = 0f, val tempC: Float? = null,
    val hoursRemaining: Float? = null, val charging: Boolean = false,
)

data class Net(
    val staSsid: String? = null, val staRssi: Int? = null,
    val apUp: Boolean = false, val apClients: Int = 0, val inetMs: Int? = null,
    val wgReachable: Boolean = false, val wgMs: Int? = null, val dish: Dish? = null,
    // Starlink data used this billing cycle (locally integrated from the dish);
    // usageCapGb is the plan cap if configured, else null (no denominator).
    val usageBytes: Long = 0, val usageCapGb: Float? = null,
    val usageCycleStartEpochDay: Long = 0,
)

data class Dish(
    val uptimeS: Long = 0, val latencyMs: Float? = null,
    val downMbps: Float? = null, val upMbps: Float? = null,
    val obstructedPct: Float? = null, val currentlyObstructed: Boolean = false,
    val alertCount: Int = 0,
)

data class Tilt(
    val rollDeg: Float = 0f, val pitchDeg: Float = 0f,
    val latG: Float = 0f, val lonG: Float = 0f,
)

data class Cam(
    val reachable: Boolean = false, val ip: String? = null, val rtspRelayPort: Int = 8554,
)
