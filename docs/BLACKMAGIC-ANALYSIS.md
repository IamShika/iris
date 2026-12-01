# Blackmagic Camera — reverse-engineering notes

Target: `com.blackmagicdesign.android.blackmagiccam` **3.3.0.0108** (XAPK, versionCode 105, minSdk 33).
Artifact: `_incoming/bm.xapk` → base APK 29 MB + `config.arm64_v8a.apk` 58 MB + splits.
Method: XAPK unpack, DEX API fingerprinting, JADX 1.5.0 decompile (9,486 Java sources), asset/`.so` inventory, `apkanalyzer` metadata.

Everything below is either **verified** (with the file or string it came from) or marked
**unknown**. Nothing here was obtained by running the app.

---

## 1. Camera API: Camera2 only

| Check | Result |
|---|---|
| `android/hardware/camera2` refs | 14 |
| `androidx/camera` refs | **0** (no CameraX) |
| legacy `android.hardware.Camera` | none in app code |
| `CameraCaptureSession` | `camera/l.java`, `camera/f.java` |
| `ImageFormat$RAW`, `DngCreator` | **0** — no RAW/DNG in this version |

The camera2 request keys actually used (counted across all DEX) show exactly which
controls the app drives:

```
CONTROL_AF_REGIONS (6)          CONTROL_AE_MODE (5)          FLASH_MODE (4)
CONTROL_AF_MODE (4)             CONTROL_AWB_MODE (3)         CONTROL_AE_LOCK (3)
CONTROL_AE_EXPOSURE_COMPENSATION (3)  SENSOR_SENSITIVITY (2)  SENSOR_FRAME_DURATION (2)
SENSOR_EXPOSURE_TIME (2)        LENS_FOCUS_DISTANCE (2)      CONTROL_AWB_LOCK (2)
CONTROL_AF_TRIGGER (2)          CONTROL_AE_REGIONS (2)       CONTROL_AE_PRECAPTURE_TRIGGER (2)
COLOR_CORRECTION_MODE (2)       TONEMAP_MODE  NOISE_REDUCTION_MODE  EDGE_MODE
DISTORTION_CORRECTION_MODE      LENS_OPTICAL_STABILIZATION_MODE      LENS_APERTURE
CONTROL_ZOOM_RATIO              SCALER_CROP_REGION           FLASH_STRENGTH_LEVEL
```

Notable: `SENSOR_FRAME_DURATION` + `CONTROL_AE_MODE=OFF` is how the fixed shutter
angle is enforced; `LENS_APERTURE` + `CONTROL_ZOOM_RATIO` are the Android 11+
"physical lens" controls; `DISTORTION_CORRECTION_MODE`/`EDGE_MODE` back the
lens-correction / sharpening / noise-reduction toggles seen in `CameraPanelViewModel`
(`increaseSharpeningEnabled`, `reduceNoiseEnabled`, `lensCorrectionEnabled`).

## 2. The pipeline is GStreamer, not plain MediaCodec

Native libraries in `config.arm64_v8a.apk`:

```
25.3 MB  libgstreamer_android.so      the media graph
13.5 MB  libdavcloudclient.so         Blackmagic Cloud upload
 8.5 MB  libOne.so                    core
 2.6 MB  libdavstreamd.so   1.2 MB libdavstream.so   streaming / SRT
 1.1 MB  libnativeplayer.so           clip playback
 1.1 MB  libinsbase2.so
 0.2 MB  libgraphics-core.so          GPU helpers
 0.1 MB  libusb-1.0.so                USB devices (SSD / UVC / demands)
~0.0 MB  liblutparser.so              LUT parsing
~0.0 MB  libbmdaudio.so               audio engine
~0.0 MB  libtentacle-lib.so           Tentacle timecode hardware sync
```

Java side: `GstreamerPipeline`, `GStreamManager`, `PipelineSurfaceManager`
(`camera/domain/PipelineSurfaceManager.java`, `…$attachPreviewSurface$2$1`),
`HdmiOutScreenKt$PreviewSurface`. Preview surfaces are handed to the pipeline by
`PipelineSurfaceManager.attachPreviewSurface(SurfaceTexture)`, and the surface is
released from a coroutine 1 s later (`delay(1000L); surfaceTexture.release()`).
`GstreamerPipeline.processSdpAnswer` + `ControlledHwCamera.acquireSrtPort/releaseSrtPort`
show the remote-preview path is WebRTC-style signalling over SRT ports.

So the architecture is:

```
Camera2 CaptureSession ──Surface──► GStreamer graph ──► GL/display  (HUD in Compose)
                                          └───────────► encoder ──► .mov/.mp4 + metadata
```

**LUTs and monitoring are applied inside the graph**, not on a Canvas overlay.

## 3. LUT implementation

* `liblutparser.so` does the parsing; the app only handles serialised `Lut` objects.
* Built-in LUTs: `assets/bmc_luts/{Rec.709, Rec.2020, P3_D65}/<name>.obj` —
  10 looks × 3 colour spaces (`Cinema Teal, Day Night, Dusty, Monochrome, Nature,
  Nostalgic, Paloma, Rift, Vivid, Warm Fade`).
* Despite the `.obj` extension these are **Java-serialised**
  (`0xACED0005`, class `com.blackmagicdesign.android.utils.luts.Lut`,
  `serialVersionUID = 5153654059787199196`). Fields:

```java
String description; String fileName;
boolean isInVideoRange, isOutVideoRange;
List<float[]> lut1dArrays; int lut1dSize;   // identity 1D = 3 × 1024 floats
byte[] lut3dArray;         int lut3dSize;   // 33³ RGBA bytes
```

`identity_3d_lut` in the DEX is 33 bytes of header + the classic 2×2×2 identity
corner encoding; a full 33³ cube is 144,043 bytes on disk, confirming **33³ (35937
entries)** with 8-bit RGBA plus a header. The video-range flags mean the app
converts full↔video range around the lookup — the usual cause of washed-out LUTs
when the tag is wrong.

## 4. Monitoring tools (focus assist / zebra / false colour)

* `utils/entity/FocusAssist` → `{ PEAKING, COLORED_LINES }` (default `COLORED_LINES`).
* `utils/entity/FocusAssistColor` → `WHITE(-1), BLACK(-16777216), RED(-65536),
  GREEN(-16711936), BLUE(-16776961)` — plain ARGB ints.
* Zebra and false colour appear as pipeline/settings enums (`ZEBRA`, `FALSE_COLOR`
  in `camera/pipeline/*`, `SettingsManager.isHdmiFocusAssistAvailableFlow`,
  `EftsViewModel.showFalseColorIndicatorFlow`, `EftOption`).
* Documented ranges (Blackmagic tech specs): zebra 75–100 %, focus assist 1–100 %,
  guides thirds/crosshair/dot. The percentage is a *threshold/intensity*, handed to
  the GPU stage — there is no per-pixel Java code for it.

## 5. Audio

`recorder/audio/NativeAudioEngine` is a JNI shell:

```java
native int  getMinBufferSize(int, int, int);
native long init(int, int, int, int);
native int  readShort(long, short[]);   // ← 16-bit PCM into native engine
native boolean release(long);
```

`AudioDeviceDetector` uses `AudioDeviceCallback` to follow USB/Bluetooth mic
hot-plug. So Blackmagic Camera's own capture path is **16-bit** internally.

For the **32-bit** requirement, Hi-Res Audio Recorder (`hires.apk`,
`com.stereomatch.utilitygenericrecorder`) is the reference:

```java
new AudioRecord(source, sampleRate,
                channels == 1 ? 16 : 12,      // CHANNEL_IN_MONO : CHANNEL_IN_STEREO
                bits32 ? 4 : 2,               // ENCODING_PCM_FLOAT : ENCODING_PCM_16BIT
                minBufferSize);
```

i.e. "32-bit recording" = `AudioFormat.ENCODING_PCM_FLOAT`. Container writers are
native (`libmp3lame`, `libvorbis`, `libogg`, `libvocode`, `libnative`).

## 6. Other verified subsystems

* `remote/{hwcam,jni,livestream,signaling,control,model}` — remote camera control
  (Blackmagic hardware cameras, SRT preview, HDMI-out screen `HdmiOutScreenKt`).
* `metadataeditor/{containers,codecs,platform}` — writes clip metadata into
  MOV/MP4 containers (that is how camera/lens/timecode data reaches Resolve).
* `cloud/{oauth,api,protobuf}` + `libdavcloudclient` — Blackmagic Cloud upload.
* UI is Jetpack Compose (`CameraScreenKt`, `CameraPanelKt`), state via
  `CameraScreenViewModel` / `CameraStateController`; HUD is Compose, drawn over
  the GStreamer preview surface.
* Permissions: CAMERA, RECORD_AUDIO, MODIFY_AUDIO_SETTINGS, BLUETOOTH(+SCAN/CONNECT),
  USB_PERMISSION, INTERNET, LOCATION, READ_MEDIA_VIDEO, WRITE_EXTERNAL_STORAGE, MIDI.

## 7. Unknowns / limits of this pass

* Core classes are R8-obfuscated (`camera/l.java`, `camera/f.java`, `pipeline/d.java`),
  so control flow is readable but names are lost; some jadx enums did not restore.
* The GStreamer graph is built in native code — the exact element list (encoder,
  muxer, `ahcsrc`/`amcvidenc`) is **not** in the DEX. Only `GstBmdCameraMetadata`
  and the Java-side bridge are visible.
* Shaders live inside `libgraphics-core.so` / GStreamer plugins, not in assets.
* No runtime observation was performed — nothing here proves behaviour at runtime,
  only what the shipped artifact declares.
* This version (3.3) predates the REST API remote control added in 3.4.

---

## 8. What this means for our app

Our base (Open Camera 1.44 + this fork) is Camera2 + a Canvas overlay. Blackmagic's
monitoring features are **impossible on a Canvas overlay** — they need the frame in
a GPU texture. The faithful equivalent for us:

1. **Replace direct camera→TextureView preview with an EGL pipeline**:
   `SurfaceTexture(OES)` → fragment shaders → screen, and tee the same texture into
   a `MediaCodec` input surface for recording. (Blackmagic uses GStreamer; we can
   stay pure-Android with EGL + MediaCodec and no 25 MB native dependency.)
2. Shader chain, in the order Blackmagic's HUD implies:
   `OES sample → colour-space/range (video vs full, Rec.709/2020) → LOG curve or LUT
   (33³, trilinear) → false colour / zebra overlay → focus peaking edge detect →
   display`, with the encoder tapping the chain *before* monitoring overlays and
   *after* the LUT/LOG choice.
3. **LUT format**: support both `.cube` (industry standard, what DaVinci exports) and
   Blackmagic's serialised `.obj` so their built-in looks can be read. Range flags
   matter: normalise LUT input/output range explicitly.
4. **Focus assist**: implement `PEAKING` and `COLORED_LINES` with the same colour set
   (white/black/red/green/blue) and a 1–100 % intensity, on luminance high-pass.
5. **Zebra**: 75–100 % threshold, diagonal stripes in the shader.
6. **Shutter angle**: prefer `SENSOR_FRAME_DURATION` + `SENSOR_EXPOSURE_TIME` with
   `CONTROL_AE_MODE=OFF`; `exposure_ns = angle/360 × 1e9/fps`, locked per project fps.
7. **32-bit audio**: `AudioRecord` with `ENCODING_PCM_FLOAT` into a native/JNI PCM
   ring, then encode AAC (or PCM/master) — this is the Hi-Res Audio Recorder path,
   and it is independent of the video pipeline, so it can ship before the GPU work.
8. **Metadata**: write a `com.blackmagic`-style key/value block into MP4 via
   `MediaMuxer` metadata (Android 10+ `setOutputFormat` + `MEDIA_MUXER` custom keys)
   or a sidecar JSON if the container rejects unknown keys.

Order of work (each step keeps the app building and installable):

| Step | Work | Verified by |
|---|---|---|
| 1 | Camera-API selector: Camera1 / Camera2 / CameraX backends | compiles, APK builds |
| 2 | EGL preview pipeline + shader chain (LOG, LUT, false colour, zebra, peaking) | compiles; visual check on device |
| 3 | 32-bit float audio capture for video | compiles; WAV probe on device |
| 4 | LUT manager (`.cube` import + bundled 33³ looks), rendered into the encoder path | compiles; visual check |
| 5 | HUD: monitor presets, shutter-angle lock, per-lens profiles | compiles; visual check |
