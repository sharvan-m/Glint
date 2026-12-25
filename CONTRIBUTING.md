# Contributing to Glint

Thanks for helping to improve Glint.

## Report a problem

Open an [issue](https://github.com/sharvan-m/Glint/issues) with:

- your phone model and Android version
- the Glint version
- what you did, what you expected and what happened

For shot tracking problems, describe the scene and the lighting too. Issues are public, so remove anything private from screenshots.

## Make a change

1. For anything larger than a small fix, open an issue first so we can agree on the approach.
2. Create a branch from `main`.
3. Keep the change focused and match the style of the code around it.
4. Run the tests and build:

   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```

5. Try camera changes on a real phone. An emulator cannot show how well tracking works.
6. Open a pull request that says what changed and how you tested it. Add a screenshot for visual changes.

## Ground rules

- **Original work only.** Do not add names, artwork, text, presets or code copied from another app.
- **Keep it private.** Do not add internet access, ads or analytics.
- **Protect originals.** Editing must never overwrite the photo a person started with.
- **Leave out private files.** Never commit APKs, signing keys, passwords or personal photos.

## Releases (maintainer)

Every version is published on GitHub Releases with its APK and SHA-256 checksum. While Glint is unfinished, versions go out as pre-releases. A full release needs tracking to pass on a real phone first.

1. In `app/build.gradle.kts`, raise `versionCode` by one and set `versionName`.
2. Give the version a dated section in `CHANGELOG.md`, for example `## [0.2.0] - 2027-01-15`.
3. Update the status and install notes in `README.md` if they have changed.
4. Commit and push to `main`.
5. Build and sign the APK. This does not publish anything:

   ```bash
   GLINT_KEYSTORE=/path/to/release.jks ./scripts/release.sh
   ```

6. Install that APK on a phone and try it. For a full release, tracking must pass on a real phone.
7. Publish the same APK you tested:

   ```bash
   ./scripts/release.sh --publish --prerelease          # unfinished test version
   ./scripts/release.sh --publish --phone-test-passed   # full release
   ```

The script needs Bash, the Android SDK build tools and a logged-in [GitHub CLI](https://cli.github.com/). On Windows, run it in Git Bash. It asks for the key password when it signs.

Keep the signing key outside the project and back it up. Android only installs an update signed with the same key as the version already on the phone.
