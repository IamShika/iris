# Design

<!-- impeccable:design-schema 1 -->

## World

**Cinema hardware.** IRIS looks like the body of a camera and the software of a field monitor: near-black surfaces that disappear around the image, one warm amber signal colour reserved for the active state and the record lamp, hairline rules instead of drop shadows, and numerals set in a tabular monospace so exposure values line up as they change. Nothing is glossy, nothing floats; panels read as machined inserts and controls as physical stops.

Reference points in behaviour, not in asset: Blackmagic Camera's restraint, a RED body's labelling, a light meter's face.

## Colour

| Token | Value | Use |
|---|---|---|
| `iris_base` | `#0A0B0D` | app background behind preview, settings background |
| `iris_surface` | `#14171B` | panels, popup container, settings rows |
| `iris_surface_raised` | `#1C2126` | pressed/hover control fill |
| `iris_hairline` | `#2C333B` | 1 dp separators and control borders |
| `iris_text` | `#F3F5F8` | primary labels and icons |
| `iris_text_dim` | `#98A2AE` | secondary labels, units, hints |
| `iris_accent` | `#F2A03D` | active control, selected value, sliders |
| `iris_record` | `#E8402A` | recording state only |
| `iris_control_bg` | `#B314171B` | translucent fill behind icon buttons on the preview |

Amber is a signal, not decoration: at most one amber element per screen region. Red appears only while recording.

## Type

- Labels and control names: system sans (`sans-serif-medium`), 12–13 sp, uppercase only for mode/state labels, `letterSpacing` 0.08.
- Exposure data (ISO, shutter, EV, focal): `monospace`, tabular, 14–16 sp, `iris_text`; units in `iris_text_dim` at 11 sp.
- Section headings in settings: 12 sp uppercase, `iris_text_dim`, 0.12 letter spacing.
- Numerals change without reflow: no proportional digits anywhere a value updates.

## Icons

One authored family, 24 dp grid, 2 dp stroke, round caps and joins, white; filled only where state demands (record, selected flash). No emoji, no mixed icon libraries, no filled-and-outlined mix inside one row.

## Shape and depth

- Radii: 4 dp for controls, 8 dp for panels, full pill only for the smallest toggles.
- Depth comes from tone (`surface` over `base`) plus a 1 dp `hairline`, never a soft shadow.
- The shutter is the one deliberately physical object: 3 dp outer ring, filled inner disc, 2 dp press travel.

## Motion

Mechanical, short, and only on state change: 120 ms decelerate for press, 180 ms for panel reveal, crossfade for mode change. No bounce, no spring, no entrance animation on every control. Respect the system animation setting.

## Layout

The screen is a camera body seen flat: an image plane, a machined plate along one edge, a rail down another.

- **Image plane.** Full-bleed preview; no panel, card or frame is ever drawn over the middle of it.
- **Capture plate.** A 104 dp strip of `iris_surface` along the bottom edge, separated from the image by a 1 dp `iris_hairline`. On it: gallery at the leading corner, the 96 dp shutter centred on the short edge, photo/video switch beside the shutter, camera flip at the trailing corner. Nothing else sits on the plate.
- **Technical rail.** A column of 48 dp plates down the leading edge, top to bottom: settings, flash, exposure, exposure lock, then audio / trash / share when they are live. Each plate is a hairline square with 4 dp gaps; the rail never crosses the capture plate or the mode rail.
- **Mode rail.** Top trailing corner, three labelled segments — PHOTO, VIDEO, CINEMA — in a hairline plate. The chosen one is filled amber in dark letters; the others are `iris_text_dim`. It is the only text on the capture screen.
- **Zoom.** Just above the plate on the trailing edge, one 150 dp track with an amber fill and a white handle; the +/− pair sits above it when enabled. Focus distance takes the same slot on the leading side.
- **Mirroring.** The rail and the shutter's side controls swap edges with the left/right-handed setting; the plate itself never moves.
- Every touch target ≥48 dp with ≥8 dp separation; icon-only controls carry content descriptions. Nothing is anchored to Open Camera's old right-hand capture column, and no control floats unanchored on the image.

## Bans in this world

Gradient text, glassmorphism, oversized rounded cards, coloured left borders, decorative shadows, mixed icon weights, and any label that animates or wraps.
