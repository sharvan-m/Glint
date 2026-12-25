#!/usr/bin/env bash
# Builds, signs and publishes a Glint release.
#
#   GLINT_KEYSTORE=/path/key.jks scripts/release.sh     Test, build and sign. Publishes nothing.
#   scripts/release.sh --publish --phone-test-passed    Publish the APK built above.
#
# The two steps are separate so that the APK tested on a phone is the one people download.
set -euo pipefail
cd "$(dirname "$0")/.."

repo="sharvan-m/Glint"
die() { echo "Error: $*" >&2; exit 1; }

publish=false; tested=false
for arg in "$@"; do
  case "$arg" in
    --publish) publish=true ;;
    --phone-test-passed) tested=true ;;
    -h|--help) sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) die "unknown option: $arg" ;;
  esac
done

if $publish && ! $tested; then
  die "test tracking on a real phone first, then add --phone-test-passed"
fi

version=$(sed -n 's/^ *versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
code=$(sed -n 's/^ *versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && -n "$code" ]] || die "could not read the version from app/build.gradle.kts"
tag="v$version"
name="Glint-$version.apk"
out="build/release"

[[ -z "$(git status --porcelain)" ]] || die "commit or remove your local changes first"
commit=$(git rev-parse HEAD)

if ! $publish; then
  key="${GLINT_KEYSTORE:-}"
  [[ -n "$key" ]] || die "set GLINT_KEYSTORE to the path of your release key"
  [[ -f "$key" ]] || die "no key found at $key"
  sdk="${ANDROID_HOME:-}"
  if [[ -z "$sdk" && -f local.properties ]]; then
    sdk=$(sed -n 's/^sdk\.dir=//p' local.properties | tr -d '\r' | sed 's/\\\(.\)/\1/g')
  fi
  [[ -n "$sdk" ]] || die "set ANDROID_HOME to your Android SDK folder"
  sdk="${sdk//\\//}"
  tools=$(ls -d "$sdk"/build-tools/* 2>/dev/null | sort -V | tail -n 1)
  [[ -n "$tools" ]] || die "no Android build tools found in $sdk"
  signer="$tools/apksigner"
  [[ -f "$signer" ]] || signer="$tools/apksigner.bat"

  rm -rf "$out"
  ./gradlew clean testDebugUnitTest assembleRelease
  mkdir -p "$out"
  "$signer" sign --ks "$key" --out "$out/$name" app/build/outputs/apk/release/app-release-unsigned.apk
  "$signer" verify --print-certs "$out/$name"
  (cd "$out" && sha256sum --text "$name" > "$name.sha256" && cat "$name.sha256")
  echo "$commit" > "$out/commit"
  echo "Built $out/$name (version code $code). Nothing was published."
  echo "Next: test it on a real phone, then run scripts/release.sh --publish --phone-test-passed"
  exit 0
fi

[[ -f "$out/$name" && -f "$out/$name.sha256" && -f "$out/commit" ]] || die "build $tag first by running this script without --publish"
[[ "$(cat "$out/commit")" == "$commit" ]] || die "the code changed after this APK was built. Build and test it again"
(cd "$out" && sha256sum --check "$name.sha256")

git fetch --quiet origin main
[[ "$commit" == "$(git rev-parse origin/main)" ]] || die "push this commit to main first"
[[ -z "$(git ls-remote --tags origin "refs/tags/$tag")" ]] || die "$tag already exists. Raise the version first"

heading="## [$version] - "
line=$(grep -F "$heading" CHANGELOG.md || true)
[[ "$line" =~ [0-9]{4}-[0-9]{2}-[0-9]{2} ]] || die "give $version a release date in CHANGELOG.md"
awk -v h="$heading" 'index($0, h) == 1 { on = 1; next } on && /^## \[/ { exit } on' CHANGELOG.md > "$out/notes.md"

gh release create "$tag" "$out/$name" "$out/$name.sha256" \
  --repo "$repo" --target "$commit" --title "Glint $version" --notes-file "$out/notes.md"
