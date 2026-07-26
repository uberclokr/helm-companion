package com.xterra.helmcompanion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * A small map centred on the vehicle's live GPS fix, marking its position and
 * following it as it moves. Same MapLibre engine and USGS-topo basemap as the
 * head unit's nav pane (keyless), but tiles load over the *phone's* own
 * internet — this never touches the vehicle's Starlink traffic profile.
 *
 * MapView is a legacy Android View with its own lifecycle, so we forward the
 * host composable's lifecycle events and tear it down on dispose. The vehicle
 * marker is a GeoJSON point + circle layer (no annotation plugin needed); its
 * geometry is rewritten in place each time the fix updates so the map need not
 * reload.
 */
@Composable
fun VehicleMap(lat: Double, lon: Double, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapRef = remember { mutableStateOf<MapLibreMap?>(null) }

    // MapLibre must be initialised before any MapView is created.
    remember { MapLibre.getInstance(ctx); true }
    val mapView = remember { MapView(ctx).apply { onCreate(null) } }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Move the marker + follow the camera when the fix changes.
    LaunchedEffect(lat, lon) {
        val map = mapRef.value ?: return@LaunchedEffect
        map.style?.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(pointJson(lat, lon))
        map.animateCamera(CameraUpdateFactory.newLatLng(LatLng(lat, lon)))
    }

    AndroidView(modifier = modifier, factory = {
        mapView.also { mv ->
            mv.getMapAsync { map ->
                mapRef.value = map
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.setAttributionMargins(12, 0, 0, 12)
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(lat, lon)).zoom(14.0).build()
                map.setStyle(Style.Builder().fromJson(TOPO_STYLE)) { style ->
                    style.addSource(GeoJsonSource(SRC, pointJson(lat, lon)))
                    style.addLayer(CircleLayer(DOT, SRC).withProperties(
                        PropertyFactory.circleRadius(8f),
                        PropertyFactory.circleColor("#FF8A00"),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2.5f),
                    ))
                }
            }
        }
    })
}

private const val SRC = "veh_src"
private const val DOT = "veh_dot"

private fun pointJson(lat: Double, lon: Double) =
    """{"type":"Feature","geometry":{"type":"Point","coordinates":[$lon,$lat]}}"""

// USGS The National Map topo — keyless XYZ raster ({z}/{y}/{x}), same base the
// head unit uses. 256px tiles.
private val TOPO_STYLE = """
{
  "version": 8,
  "name": "Helm Companion Topo",
  "sources": {
    "base": {
      "type": "raster",
      "tiles": ["https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}"],
      "tileSize": 256,
      "maxzoom": 16,
      "attribution": "USGS The National Map"
    }
  },
  "layers": [ { "id": "base", "type": "raster", "source": "base" } ]
}
""".trimIndent()
