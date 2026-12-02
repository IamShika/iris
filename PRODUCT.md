# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

Android photographers and videographers who want camera-app control a phone's stock app withholds: manual ISO, shutter, focus distance and white balance; RAW capture; LOG profiles; focus peaking and zebras. They shoot deliberately, often on a phone that is not their primary camera, and they compare the app against dedicated cinema hardware rather than against a social camera app.

## Product Purpose

IRIS is a professional-grade camera for Android. It exists so that a phone can be operated with the same intent as a cinema camera: every exposure decision is explicit, every assist is visible, and nothing is hidden behind an automatic mode. Success means a shooter trusts the viewfinder enough to make a take with it.

## Positioning

A full manual, hardware-feeling camera built on the long tail of Android camera hardware: Camera1, Camera2 and CameraX behind one interface, with the shooting assists (peaking, zebra, false colour, LUT preview) that usually require external monitors, and a UI that treats the operator as a professional instead of hiding controls behind menus.

## Operating Context

Held in one or two hands at eye level, outdoors and in dim interiors, frequently in landscape and rotated; used with the screen as the only reference in bright sun; settings changed between takes; footage and stills pulled to an editor afterwards. Users compare it to Blackmagic Camera and to their own mirrorless bodies.

## Capabilities and Constraints

- Three shooting characters in one app, chosen from the mode rail: PHOTO (stills with the full still feature set), VIDEO (moving image), CINEMA (moving image with the exposure desk open, so every exposure decision is made by hand). IRIS is those three apps' jobs in a single body, not a reskin of one of them.
- Camera API selectable: `auto`, Camera1, Camera2, CameraX. Video falls back to Camera2 because CameraX cannot feed a `MediaRecorder` surface.
- Manual ISO, exposure time, focus distance, Kelvin white balance, AE lock, FPS range, zoom.
- Existing Open Camera feature set: HDR, panorama, burst/bracketing, RAW (DNG), auto-stabilise, photo/video modes, widgets, shortcuts.
- Planned and still to build: LOG recording, realtime LUT preview, focus peaking, zebra, false colour, 360 picture mode, 32-bit audio, storage backup, remote capture, multi-camera profiles.
- Shipping constraint: the app installs alongside the user's existing Open Camera, so it uses applicationId `com.iamshika.iris` while the Java source package remains `net.sourceforge.opencamera`.
- Distribution: GitHub Actions builds a signed APK artifact; one stable signing identity across updates.

## Brand Commitments

- Name: IRIS. Concept: the aperture/eye — light entering through a controlled opening.
- Voice: precise, technical, unembellished. Labels name the actual parameter, never a marketing word.

## Evidence on Hand

- Working source tree and a green CI pipeline with signed debug and release APKs.
- `docs/BLACKMAGIC-ANALYSIS.md`: documented behaviour and architecture study of Blackmagic Camera. Reference only; no third-party code or assets.
- No user testimonials, press, benchmarks or customer logos exist and none may be invented.

## Product Principles

1. The operator decides: auto is an available mode, never the assumption.
2. Show the number. Exposure, ISO, shutter and focus are read as values, not as vibes.
3. Chrome must never compete with the image; controls sit at the edge and dim when shooting.
4. Every control states what it changes, at a touch target a thumb can hit while holding the phone to the eye.
5. The camera should feel like hardware in the hand: physical, predictable, mechanical feedback over decorative motion.

## Accessibility & Inclusion

Touch targets 48 dp minimum, content descriptions on every icon-only control, text sized in sp, contrast at 4.5:1 for labels on the viewfinder scrims, and dark-by-default because the app is used in low light and next to a bright preview.
