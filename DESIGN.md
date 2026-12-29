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

The shutter is the one authored kinetic moment. It is a six-blade iris: blades close in 90 ms on press, snap open with a 280 ms amber ripple on release, and breathe red at 700 ms while recording video. When the first live preview frame arrives, six dark aperture blades rotate open across the viewfinder in 640 ms and uncover the image. Photo capture flashes a 200 ms white frame and outlines the capture in amber. All of this motion reads the system animator scale: when animations are off, the shutter, reveal, flash, recording breath and blinking lamp cut straight to their end state.

## Layout

- Viewfinder is the ground; controls live in the corners and the bottom edge, inside the safe area, and never overlap the shutter column.
- The capture column is centred on the short edge: shutter, mode switch below, camera flip above.
- The top-right controls share one plate that sits 8 dp inside the top and right edges, plus the display cutout safe inset, so rounded corners and punch-holes never cover a button: segments butt together, so they read as a single machined strip rather than five floating buttons. The gallery segment is icon-only, never a photo thumbnail.
- The viewfinder carries four hairline corner marks at 8 dp inset: the image area reads as a monitor frame. The marks turn breathing red while recording.
- Exposure telemetry is a monospace readout: ISO and shutter in `iris_text`, amber while exposure is held manual, dimmed while AE meters; a second dim line carries white balance in Kelvin and zoom above 1.0x only, and the line disappears when it has nothing to say. While recording, a dark chip with a blinking red lamp shows a `HH:MM:SS:FF` timecode.
- Settings is a machined list on `iris_base`: a large screen title at the top, uppercase category headings in `iris_text_dim` with a hairline rule below, one hairline divider between rows, and the current value in each row's summary. Copy is sentence case and names the outcome ("Show quick messages", "Control placement", "On-screen display").
- Every touch target ≥48 dp; icon-only controls carry content descriptions.

## Bans in this world

Gradient text, glassmorphism, oversized rounded cards, coloured left borders, decorative shadows, mixed icon weights, and any label that animates or wraps.
