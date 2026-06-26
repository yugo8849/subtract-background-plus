# Subtract Background Plus (for ImageJ / Fiji)

A clean, **full-resolution**, multi-mode background subtraction plugin.

## Why this exists

Fiji's built-in **Subtract Background...** (`ij.plugin.filter.BackgroundSubtracter`)
does two things that create artifacts on dark / low-signal images:

1. **Internal shrinking.** For radii > 10 px it min-pools the image down (factor
   2 / 4 / 8) before rolling the ball, then **re-enlarges the background by bilinear
   interpolation**. In flat dark regions this leaves block / wave patterns. The
   "Disable smoothing" checkbox does **not** turn this off.
2. **Pre-smoothing.** A 3×3 mean is applied before estimation by default, which can
   produce negative halos around bright edges.

> Note: the original IMD plugin's "subtract background" was simply calling
> `IJ.run("Subtract Background...")`, i.e. the built-in above — so it inherited
> exactly these artifacts. This plugin is a fresh, independent implementation.

**Subtract Background Plus** estimates the background at **full resolution** (no
shrink, no interpolation), which removes the dark-image block/wave artifacts. It keeps
a Gaussian **pre-smoothing** step (default sigma 2 px), which is essential for any
opening-based method: without it the rolling ball / disk contacts the noisy surface
only at noise peaks and **stamps its own shape into the background** ("ball imprint"
domes). It is designed so new background models can be dropped in easily.

> Lesson (v0.1.0 → v0.1.2): turning pre-smoothing *off* for "cleanliness" was wrong —
> it caused strong ball-imprint domes on real noisy images. The dark-image artifact
> you originally saw came from the built-in's **shrink + bilinear re-enlargement**,
> not from pre-smoothing. v0.1.2 keeps pre-smoothing and drops only the
> shrink/interpolation.

## Methods

| Method | What it is | Notes |
|---|---|---|
| **Rolling ball (full resolution)** | Grayscale opening with a hemispherical structuring element — the faithful Sternberg rolling ball, no shrink | Most familiar; slowest for large radius |
| **Sliding paraboloid (separable, fast)** | Separable parabolic opening, O(n) per scan line, full resolution | **Recommended** for large images / stacks; fast and artifact-free |
| **Morphological opening (flat disk)** | Flat disk structuring element | Sharper background model |

All run on 8-bit, 16-bit and 32-bit grayscale images and stacks. Computation is in
float; ImageJ converts back to the source type.

## Install

1. Go to the [Releases](../../releases) page and download the latest `.jar` file.
2. Copy the `.jar` into ImageJ/Fiji's `plugins/` folder and restart.
3. It appears under **Plugins ▸ Background ▸ Subtract Background Plus**.

## Parameters

- **Radius (pixels)** — ball / disk radius (or paraboloid curvature scale). Use a
  value **larger than the largest object** you want to keep.
- **Light background (dark objects)** — for dark objects on a bright field. Output
  carries objects as positive deviations on a flat zero (contrast effectively
  inverted), which is convenient for downstream analysis.
- **Create background (don't subtract)** — output the estimated background itself
  (for inspection / your own subtraction).
- **Smoothing sigma (px)** — Gaussian pre-smoothing applied before estimation.
  **Keep this at ~1–2 (default 2)** for the rolling ball / disk, otherwise you get
  ball-imprint domes. Set 0 only if your image is already smooth. The background is
  always clamped to never exceed the original (prevents over-subtraction).
- **Background post-smoothing sigma (px)** — optional extra smoothing of the estimated
  background surface; 0 = off. Rarely needed once pre-smoothing is on.
- **Shrink factor (ball/disk)** — speed/quality knob for the morphological methods.
  `1` = full resolution (cleanest). Increase only if you need speed and accept some
  blockiness. (No effect on the paraboloid, which is already fast.)
- **Preview** — live preview on the current slice.

## Performance

Full-resolution rolling ball is O(width · height · πr²). For large radii on big
stacks, prefer **Sliding paraboloid** (O(n) per line) — it gives an equivalent clean
background far faster. Stacks are parallelized across slices, and the morphological /
paraboloid passes are parallelized across rows/lines.

## Build from source

```
mvn clean package
# -> target/Subtract_Background_Plus-0.1.2.jar
```

(`pom.xml` pulls ImageJ `ij:1.54f` from the SciJava Maven repo, same as the IMD
project.)

## Architecture — adding a new mode later

The numerical core is in `BgCore.java` and is **completely independent of ImageJ**
(operates on a `float[]`), so it is unit-testable on its own (see `BgCoreTest.java`).

To add a mode:

1. Add an entry to `BgCore.Method` (label shown in the dialog).
2. Implement the estimator as a method returning a `float[]` background, and add a
   `case` in `BgCore.estimate(...)`.

The structuring-element opening (`erodeSE` / `dilateSE`) is generic: the rolling ball
and flat disk differ only in their SE heights (`buildStructuringElement(radius, ball)`),
so e.g. a top-hat, median-based, or polynomial-fit background can reuse the same
plumbing. The ImageJ GUI layer (`Subtract_Background_Plus.java`) needs no changes —
it just lists `BgCore.Method.labels()`.

## Validation

`BgCoreTest` builds a synthetic low-signal image (dark baseline + smooth background +
bright blobs + read noise) and checks, for every method:

- background never exceeds the image (no over-subtraction),
- a signal-free dark ROI after subtraction has residual = pure read noise with **no
  structured (block/wave) pattern**,
- bright objects are preserved.

## License

MIT (same as the IMD project).

---
Developed with assistance from Claude (Anthropic).
