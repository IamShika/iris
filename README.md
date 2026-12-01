# IRIS

A camera app for Android. IRIS is a heavily modified fork of
[Open Camera](https://opencamera.org.uk/) by Mark Harman, extended with a choice of
camera APIs, and (in progress) a GPU image pipeline for LOG recording, LUTs and
Blackmagic-style monitoring tools.

## Camera APIs

Settings → *Camera API* lets you pick the backend:

| Option | Backend | Notes |
| --- | --- | --- |
| `Auto` | Camera2 if the Camera2 switch is on, else Camera1 | legacy behaviour |
| `Camera1 API` | `android.hardware.Camera` | works on the widest range of devices |
| `Camera2 API` | `android.hardware.camera2` | manual exposure/focus/WB, RAW, burst, HDR |
| `CameraX API` | `androidx.camera` | photo + preview; manual controls via Camera2Interop |

CameraX cannot feed a `MediaRecorder` surface, so video recording automatically uses
the Camera2 backend; RAW, bracketing and burst-merging are also Camera2-only.

## Building

Requirements: JDK 17, Android SDK platform 33 + build-tools 33.0.2.

```bash
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease   # signed with keystore/iris-release.jks
```

CI builds both APKs on every push (`.github/workflows/build.yml`) and uploads them as
the `iris-apk` artifact.

### Signing

`keystore/iris-release.jks` and `keystore/keystore.properties` are committed so that
every build — CI or local — has the same signing identity, which Android requires for
updates to install over an existing copy.

**Security note:** anyone with this repository can sign an APK as IRIS. If you ever
publish to Play or distribute widely, move the keystore into repository secrets
(`KEYSTORE_BASE64` / `KEYSTORE_PASSWORD`) and delete it from the repo — but keep using
the *same* key, or existing installs will fail to update.

## Licence

GPL-3.0. IRIS is a derivative work of Open Camera, which is licensed under the GNU
General Public License v3; that licence requires derivatives to stay GPL-3.0.
See [LICENSE](LICENSE) and [gpl-3.0.txt](gpl-3.0.txt).

Upstream: Open Camera © Mark Harman — https://sourceforge.net/p/opencamera/code/

## Analysis notes

`docs/BLACKMAGIC-ANALYSIS.md` documents a reverse-engineering study of the Blackmagic
Camera Android app (shipped at v3.3.0) and how its behaviour maps onto this codebase.
No Blackmagic code is included here.
