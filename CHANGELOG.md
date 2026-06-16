# Changelog

All notable changes to **Subtract Background Plus** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.2] - 2026-06-16

### Changed
- Sliding paraboloid follows the background more tightly: coefficient changed from
  `a = 1/(2r)` to `a = 1/r`, matched empirically to the rolling ball of the same
  radius (object-free background RMS 32 -> 13 on the validation image, with better
  object preservation). "Radius" now means the same thing across all three methods.

## [0.1.1] - 2026-06-16

### Fixed
- Eliminated the "ball imprint" (dome) artifact on real noisy images. Pre-smoothing
  is now a Gaussian (default sigma 2 px) applied before estimation; it is essential
  for opening-based methods. v0.1.0 disabled smoothing for "cleanliness", which
  caused the structuring element to stamp its own shape into the background.
- The estimated background is always clamped to <= the original image, preventing
  over-subtraction (negative halos).

### Added
- `Smoothing sigma (px)` and `Background post-smoothing sigma (px)` dialog fields.

## [0.1.0] - 2026-06-15

### Added
- Initial release. Full-resolution, multi-mode background subtraction for ImageJ/Fiji
  that avoids the built-in's shrink + bilinear re-enlargement (the source of block /
  wave artifacts in dark images).
- Methods: Rolling ball (full resolution), Sliding paraboloid (separable), and
  Morphological opening (flat disk).
- ImageJ-independent numerical core (`BgCore`) with a standalone validation harness.
- Live preview, stack support (8/16/32-bit), light-background and create-background
  options.
