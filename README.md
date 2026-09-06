# helm-companion

Phone-side read view of the Helm head unit (2008 Xterra recon vehicle),
over the WireGuard VPN. Shares the head unit's "instrument glass" visual
language; all data arrives via the head unit's HTTP status API — no local
hardware, no serial/BLE.

## Build
- Android SDK 34, minSdk 26, arm64-only.
- Create `local.properties` with `sdk.dir=<your Android SDK path>`
  (gitignored; not committed).
- `./gradlew :app:assembleDebug`

## Connect
Default target is the head unit's WireGuard address **10.255.1.6**
(`MainActivity.DEFAULT_HOST`, editable in-app + remembered). The phone must
be on the same WG VPN. Endpoints consumed:
- `http://<host>:8080/api/status` — polled snapshot (gps/ecm/battery/net/tilt/cam)
- `rtsp://<host>:8554/live` — camera, via the head unit's RTSP relay

## Companion delivery
The head unit hosts this APK at `http://<host>:8080/companion.apk` and shows
a QR in its Settings pane. Build here, then push the APK to
`/data/data/com.xterra.helm/files/companion.apk` on the head unit to update.

## Features
Live camera (relay via the head unit) with **fullscreen mode** — tap the
video or ⛶; camera chips (FRONT/INT/REAR), rear flip, PTT and close stay
overlaid, system bars hide, back returns. **Push-to-talk**: hold the PTT
button and the phone mic streams to the truck's speakers over the VPN
(`POST /api/ptt`, raw 16 kHz PCM; music ducks while you talk). Plus the map,
engine/network/power readouts, RANGE & FUEL, and background threshold alerts.

Main head unit repo: **[uberclokr/headunit](https://github.com/uberclokr/headunit)**.

## License

[MIT](LICENSE) © 2026 Parker Hill.
