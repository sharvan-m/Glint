<p align="center">
  <img src="docs/logo.svg" width="112" alt="Glint logo">
</p>

<h1 align="center">Glint</h1>

<p align="center">
  <strong>Find the photo in front of you.</strong><br>
  An Android camera that suggests a stronger frame, guides you to it, and finishes the shot with film-style looks.
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#install">Install</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="CONTRIBUTING.md">Contributing</a>
</p>

> **Status:** [Version 2.0](https://github.com/sharvan-m/Glint/releases/tag/v2.0) is the current release. Please report problems in [Issues](https://github.com/sharvan-m/Glint/issues).

## Features

### Camera

- **Find a shot.** Tap the spark and Glint looks for faces and subjects, then marks a suggested frame with a short reason for choosing it.
- **Live guidance.** Follow prompts such as "Turn right", "Tilt up" or "Zoom in or step closer". The frame turns green when you are lined up.
- **Draw your own frame.** Drag across the part of the scene you want, and Glint guides you to that instead.
- **24 pose guides.** Standing, moving and seated silhouettes appear over the camera view, each with a short tip.
- **Light controls.** Adjust exposure, or set ISO and shutter speed by hand on phones that support it.
- **Smudge note.** Glint can tell you when the lens looks smudged. It is cautious, so it may miss a faint smudge.
- **Sounds.** Optional dial clicks and a shutter sound, with a Silent switch in the gallery.
- **The essentials.** Zoom buttons, pinch to zoom, tap to focus, flash, 3 and 10 second timers, a thirds grid, front and back cameras, and 3:4, 4:5, 1:1 and 9:16 photos.

### Editor

- **12 looks** with adjustable strength: Clean, Harbour, Apricot, Night Bus, Dry Grass, Graphite, Picnic, Matinee, Linen, Plum, Attic and Chalk.
- **Suggestions in every section.** Glint proposes a look or adjustment with a short reason, or says the photo looks good already.
- **Light, colour and film controls,** including grain, halation, glow, light leaks and dust.
- **Colour mix and curves.** Tune eight colour families, or shape brightness, red, green and blue.
- **Framing tools.** Crop, rotate, mirror, add a border or stamp the date.
- **Originals stay untouched.** Each edit is saved as a new photo. Open it again in Glint to carry on from the same settings.
- **Quick checks.** Hold the photo to see the original, undo a step, or reset everything.

### Gallery

Browse the photos you took or edited with Glint, grouped by month and filtered by originals or edits. Glint does not show the other photos on your phone. The app comes in a light theme, Pearl, and a dark theme, Smoke.

## Privacy

Glint finds and tracks shots on your phone. The app does not request internet access, has no account, and contains no ads or analytics.

| Permission | Why Glint asks |
|---|---|
| Camera | To show the camera view and take photos |
| Storage (Android 8 and 9 only) | To save photos to the phone |

Faces and subjects are found by models inside the app, so your photos are not sent anywhere for this.

Photos are saved to `Pictures/Glint` on Android 10 and later. Sharing happens only when you tap Share.

## Install

Glint needs **Android 8.0 or later** and a camera.

1. Open the [Releases page](https://github.com/sharvan-m/Glint/releases) on your phone and download the APK for the version you want. Each one comes with a SHA-256 checksum.
2. Open the file and allow the installation if Android asks.

Version 2.0 is signed with a test key. A later version with a permanent key will need a fresh install, which removes Glint's saved edit settings. Photos already saved to your phone stay there. If Android refuses to install 2.0 over 0.1, uninstall 0.1 first.

## Build from source

You need:

- JDK 17 or later
- Android SDK Platform 37.2, which you can install from Android Studio

```bash
git clone https://github.com/sharvan-m/Glint.git
cd Glint
./gradlew testDebugUnitTest assembleDebug
```

On Windows, use `gradlew.bat` in place of `./gradlew`. If Gradle cannot find the Android SDK, set `ANDROID_HOME` or add `sdk.dir` to a `local.properties` file.

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To install it on a connected phone:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## How it works

1. **Read.** Each camera frame that Glint analyses is reduced to a 72 × 96 grid of brightness and colour strength.
2. **Choose.** On-device ML Kit models find faces and objects. Glint scores possible crops by where those subjects and the detail sit, and how clean the edges are.
3. **Follow.** It matches a small brightness pattern in later frames to keep the marked frame in place as you move or zoom.
4. **Guide.** The frame's position and size become one simple instruction at a time.

Everything runs on the phone. It works best on scenes with clear detail. Glint tells you when an area is too plain to follow or when it has lost the shot.

### Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/app/glint/camera` | Camera screen, shot finder, tracker and pose guides |
| `app/src/main/java/app/glint/edit` | Editor, looks and image processing |
| `app/src/main/java/app/glint/gallery` | Glint photo gallery |
| `app/src/main/java/app/glint/ui` | Theme, icons and shared controls |
| `app/src/test` | Unit tests |
| `scripts/release.sh` | Builds, signs and publishes a release |

Glint is written in Kotlin with Jetpack Compose and CameraX.

## Contributing

Bug reports and ideas are welcome in [Issues](https://github.com/sharvan-m/Glint/issues). Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

## License

No open-source license has been chosen yet, so all rights are reserved.
