# ARCore tracking vs. package name on OnePlus (OxygenOS 16)

A minimal ARCore app (ARCore dependency only, no other libraries) to test one thing: **on OnePlus phones with
Android 16 / OxygenOS 16, ARCore tracking is bad for normal apps but fine when the app's `applicationId` is
`com.google.ar.core.examples.java.helloar`.** Related report: https://github.com/google-ar/arcore-android-sdk/issues/1791

The only difference between the two builds is the `applicationId`; code, activity class and ARCore profile are identical.

## Result on a OnePlus 12 (CPH2581, OxygenOS 16 CPH2581_16.0.10.601(EX01), Play Services for AR 1.57.262640293)
Four alternating 75 s runs, phone moved slowly over a textured floor:

| Run | Package | Tracking resets | Camera-IMU DESYNC warnings | Feature points (median) |
|---|---|---|---|---|
| 1 | com.prueba.arcore | 6 | 36 | 26 |
| 2 | com.google.ar.core.examples.java.helloar | 0 | 1 | 164 |
| 3 | com.prueba.arcore | 1 | 35 | 30 |
| 4 | com.google.ar.core.examples.java.helloar | 0 | 0 | 211 |

With the custom package ARCore logs a camera-IMU offset of about -22 / -27 ms (limit 5 ms). The frame timestamp shifts
by about +22 ms with the sample package, so a different camera path seems to be used. Caveats: one device, 2 runs per
condition, mechanism not confirmed.

On that phone `/odm/etc/camera/CameraHWConfiguration.config` (dated 2026-10-08) has:

    ArcoreApp = com.google.ar.infrastructure.compliance.arcorefactorycal;com.google.ar.core.examples.java.helloar;

## Reproduce on your phone (OnePlus 13, Nord 4, other Android 16 devices...)
Needs the Android SDK, a phone with Google Play Services for AR, and `adb`.

    ./gradlew :app:assembleDebug                                                  # com.prueba.arcore
    ./gradlew :app:assembleDebug -PappId=com.google.ar.core.examples.java.helloar # Google sample package
    # install each APK (app/build/outputs/apk/debug/); uninstall Google's own sample first if you have it

Record 75 s per build, alternating them at least twice (same place, same light):

    tools/tanda_arcore.sh <adb-serial> com.prueba.arcore custom1 75 out/
    tools/tanda_arcore.sh <adb-serial> com.google.ar.core.examples.java.helloar sample1 75 out/
    python -I tools/resumen_tandas.py out/*.log

Look at `VIO_RESET`, `DESYNC_n` (camera-IMU desync warnings) and `puntos(med)` (feature points). The app's own log
lines use tag `ARPrueba` (Spanish text; the columns above are what matters).

Also check whether your firmware has the same list, and tell us what you find:

    adb shell grep -n ArcoreApp /odm/etc/camera/CameraHWConfiguration.config

Please report results (device, OS build, ARCore version, the summary lines) in the issue linked above.

## Notes
- Do not publish an app under Google's sample package name; it is only a diagnostic here.
- Code comments and some log text are in Spanish.
- MIT license.
