# Changelog

Notable changes to Glint are listed here. Versions follow [Semantic Versioning](https://semver.org/).

## [2.0] - 2026-12-28

Includes the work that was planned as 0.2.0.

### Added

- Shot suggestions that take faces and subjects into account, found on the phone
- Zoom buttons, optional dial clicks and a shutter sound
- A note when the lens looks smudged
- Suggestions with a short reason in every editor section
- Colour mix and curves
- Pearl (light) and Smoke (dark) themes
- Undo after deleting photos on Android 11 and later
- A mark on the camera when exposure has been changed

### Changed

- New design for the camera, editor and gallery, with the Inter font
- The app no longer has any network permission

### Fixed

- RAW is offered only when the camera can save a matching JPEG. On some phones it produced nearly black photos.
- The Save button is readable when the phone forces dark mode on apps

### Known issues

- Some frames are drawn late when panels open or the gallery scrolls
- The smudge note has not been confirmed with a real smudge

## [0.1] - 2026-12-25

The first public version, published as an early pre-release. Shot tracking has not been confirmed on a real phone.

### Camera

- Shot suggestions with a short reason and live guidance
- Frames you draw yourself
- 24 pose guides in standing, moving and seated groups
- Exposure control, plus manual ISO and shutter speed on supported phones
- Zoom, tap to focus, flash, timer, thirds grid, front camera and four photo shapes

### Editor

- 12 looks with adjustable strength
- 15 light, colour and film adjustments
- Crop, rotate, mirror, borders and a date stamp
- Undo, reset and hold to compare
- Edits saved as new photos that can be reopened with their settings

### Gallery

- Glint photos grouped by month, with filters for originals and edits
