# CoreMag Logger — Android magnetic core logger

Logs the magnetic field along drill core with a phone's own sensors, corrects every reading to a
**level, north-up frame**, photographs the core as it goes, and fits everything onto the run's
**start and end meterage**.

Kotlin · Jetpack Compose · Material 3 · CameraX · minSdk 26 (Android 8.0) · targetSdk 34

---

## Build the APK

**Option A — Android Studio (recommended)**
1. Unzip, then *File ▸ Open* the `CoreMagLogger` folder (Android Studio Koala 2024.1 or newer).
2. Let Gradle sync (downloads AGP 8.5.2, Kotlin 2.0.20, Compose BOM 2024.09).
3. Plug in the phone with USB debugging on and press **Run**, or *Build ▸ Build APK(s)*.

**Option B — GitHub, no local install**
Push the folder to a GitHub repo. The included workflow `.github/workflows/build-apk.yml` builds
debug and release APKs on every push; download them from the run's **Artifacts**.

**Option C — command line** (JDK 17 + Android SDK): `./gradlew assembleRelease`
→ `app/build/outputs/apk/release/app-release.apk` (signed with the debug key so it installs directly).

---

## How it maps to the requirements

| # | Requirement | Implementation |
|---|---|---|
| 1 | Camera movement detection + direction | `camera/MotionAnalyzer.kt`: row/column brightness profiles, normalised cross-correlation with sub-pixel peak between frames → phone motion vector, direction (° clockwise from the phone's top edge, and as a compass bearing), along-core position and a tracking-quality score |
| 2 | Three axes + total field | `sensors/MagSensorEngine.kt`: raw device Bx, By, Bz and corrected X (north), Y (east), Z (down), total **F**, horizontal H, inclination, declination. Display in µT, nT or gauss; exports carry µT, nT and G |
| 3 | Tilt correction | Full 3-D rotation matrix from gravity (or fused/gyro rotation vector); the field vector is rotated into the level frame, so tilt does not change X/Y/Z. Bubble level + pitch/roll shown live |
| 4 | Azimuth correction, north-up | Same rotation removes heading; optional declination rotates to true north. Three orientation sources (see below) |
| 5 | Modern GUI | Material 3, dark/light theme, live camera view with overlays, cards, segmented controls, bottom sheets |
| 6 | Save & export | Every log saved on the phone. Export to **CSV, TXT, JSON, LAS 2.0** (text), **SVG, PDF, DXF** (vector), **PNG, JPEG, core-strip JPEG** (raster), or a **ZIP** with everything + original photos. Share sheet or *Download/CoreMag/<hole>* |
| 7 | Photos of the sensor location | Automatic photo every 0.25 / 0.5 / 1 frame width of movement (and a manual photo button) |
| 8 | Graph or digits on the image | *Core images* tab: each photo with the chosen channel's curve drawn over the exact stretch of core it shows, and/or a depth + F + XYZ label; also live on the camera view and in the PDF and strip exports |
| 9 | Fit to start/end meterage | `model/Models.kt › DepthFit`: depth is linear in camera position (or in time), first sample = start depth, last sample = end depth. Re-fit any time from the ruler button |

## New in 1.1

- **Languages:** English, فارسی, Iranian Arabic, Kurdish, Balochi, Tati, Luri and Gilaki (globe button on the home screen). Untranslated technical terms in the local languages fall back to Persian.
- **About page** with Instagram, LinkedIn and WhatsApp links.
- **Macro focus by default**, tap-to-focus on the camera view and −/+ manual focus buttons.
- **Core images** are shown rotated 90° clockwise with the log drawn over the interval.
- **Strip-log exports (PDF, PNG, JPEG):** header (project, hole ID, operator, box, from–to) and columns for depth scale (1 m / 0.1 m), core photo, lithology notes, magnetic digits and the magnetic curve. The PDF continues on A4 pages and ends with the data table.
- **Lithology tab** to enter rock descriptions per depth interval.
- **FeO calibration** (flask button): measure standards of known FeO, the app fits FeO = a + b·F and adds FeO to the live view, logs and all exports.

## Orientation modes

- **Gravity + magnetometer** – classic tilt-compensated compass. North comes from the same
  magnetometer you are measuring, so the corrected **east component Y is ≈ 0 by construction** and
  a strong anomaly also swings the heading. F, Z, H and inclination remain meaningful.
- **Fused rotation vector** – Android's gyro/accel/mag fusion. Smoother; same north caveat.
- **Gyro-locked north (recommended over magnetic core)** – uses gyro + gravity only. Point the phone's
  top edge to north (or along the core orientation line), tap **Zero north**, then log. The heading
  is independent of the core's magnetism, so X and Y show genuine directional changes. Gyro drift
  is roughly 1–3° per minute: re-zero for each run.

## Logging workflow

1. **New core log** → hole ID, box/run, start and end depth (pre-filled to continue from the last log).
2. Choose orientation mode, declination, which screen edge depth increases toward, sample rate and photo spacing.
3. On the live screen wait for *Magnetometer accuracy: medium/high* (figure-8 away from the core if not).
4. **Record**, slide the phone steadily along the core at a constant height, screen up. Good light helps
   tracking (torch button top-right); the green bar shows tracking quality.
5. **Stop & fit** → the log opens with the profile, photo overlays and table → **Export**.

## Notes on accuracy

- Phone magnetometers resolve ≈ 0.1–0.6 µT with a few µT of noise; they detect magnetite-bearing
  zones, dykes, mineralised intervals and contacts, not subtle susceptibility contrasts. Keep the
  phone at the same height above the core and away from steel trays, tools and other phones.
- Camera distance is measured in *frame widths*, so no lens calibration is needed — the run length
  you enter sets the scale. Uneven speed is handled; tracking needs visible texture.
- If the camera saw almost no motion, the fit automatically falls back to time (shown in amber).

## Project layout

```
app/src/main/java/com/coremag/logger/
  MainActivity.kt          navigation
  LoggerViewModel.kt       recording loop, photo capture, persistence
  sensors/MagSensorEngine  orientation + field rotation
  camera/MotionAnalyzer    optical-flow movement tracking
  model/Models.kt          data model, DepthFit, photo overlay geometry
  data/SessionRepository   JSON storage per log
  export/Plot.kt, Exporter.kt   all export formats
  ui/                      Compose screens and charts
```
