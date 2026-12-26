#!/usr/bin/env bash
set -euo pipefail

# Cuts a Stromrider release:
#   1. Bumps versionCode/versionName in app/build.gradle.kts (if version changed)
#   2. Commits the bump, creates annotated tag vX.Y.Z, and pushes branch + tag
#   3. Builds the release APK (unless --skip-build is passed)
#   4. Creates (or updates) the GitHub Release and uploads Stromrider-X.Y.Z.apk via `gh`
#
# Usage:
#   ./scripts/release.sh <version> [--dry-run] [--skip-build]
# Examples:
#   ./scripts/release.sh 0.1.0
#   ./scripts/release.sh 0.1.0 --skip-build
#   ./scripts/release.sh v0.2.0 --dry-run

if [ "$#" -lt 1 ]; then
  echo "Usage: $0 <version> [--dry-run] [--skip-build]" >&2
  exit 1
fi

RAW_VERSION="$1"
shift
VERSION="${RAW_VERSION#v}"
DRY_RUN=false
SKIP_BUILD=false

for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=true ;;
    --skip-build) SKIP_BUILD=true ;;
    *)
      echo "Unknown option: $arg" >&2
      echo "Usage: $0 <version> [--dry-run] [--skip-build]" >&2
      exit 1
      ;;
  esac
done

if ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Error: version must be semantic (e.g. 0.1.0), got '$RAW_VERSION'" >&2
  exit 1
fi

TAG="v${VERSION}"
GRADLE_FILE="app/build.gradle.kts"
APK_PATH="app/build/outputs/apk/release/app-release.apk"
ASSET_NAME="Stromrider-${VERSION}.apk"
BRANCH="$(git branch --show-current)"

if [ -z "$BRANCH" ]; then
  echo "Error: detached HEAD. Checkout a branch before releasing." >&2
  exit 1
fi

if [ -n "$(git status --porcelain)" ]; then
  echo "Error: working tree is not clean. Commit or stash changes first." >&2
  exit 1
fi

if ! command -v gh >/dev/null 2>&1; then
  echo "Error: GitHub CLI (gh) is required. Install with: brew install gh" >&2
  exit 1
fi

CURRENT_NAME="$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)".*/\1/p' "$GRADLE_FILE")"
CURRENT_CODE="$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+).*/\1/p' "$GRADLE_FILE")"

if [ -z "$CURRENT_NAME" ] || [ -z "$CURRENT_CODE" ]; then
  echo "Error: could not read versionCode/versionName from $GRADLE_FILE" >&2
  exit 1
fi

NEED_BUMP=false
NEW_CODE="$CURRENT_CODE"
if [ "$CURRENT_NAME" != "$VERSION" ]; then
  NEED_BUMP=true
  NEW_CODE=$((CURRENT_CODE + 1))
fi

TAG_EXISTS=false
if git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null; then
  TAG_EXISTS=true
fi

echo "Branch:      $BRANCH"
echo "Current:     $CURRENT_NAME (versionCode $CURRENT_CODE)"
echo "Target:      $VERSION (versionCode $NEW_CODE) -> tag $TAG"
echo "APK asset:   $ASSET_NAME (skip-build=$SKIP_BUILD)"
echo "Tag exists:  $TAG_EXISTS"

if [ "$DRY_RUN" = true ]; then
  WILL_BUILD=true
  [ "$SKIP_BUILD" = true ] && WILL_BUILD=false
  echo "[dry-run] Would bump=${NEED_BUMP}, commit (if bumped), build=${WILL_BUILD}, tag ${TAG} (if missing), push, and upload ${ASSET_NAME} via gh."
  exit 0
fi

gh auth status >/dev/null 2>&1 || {
  echo "Error: gh is not authenticated. Run: gh auth login" >&2
  exit 1
}

if [ "$NEED_BUMP" = true ]; then
  perl -i -pe "s/versionCode = [0-9]+/versionCode = ${NEW_CODE}/; s/versionName = \"[^\"]+\"/versionName = \"${VERSION}\"/" "$GRADLE_FILE"
  git add "$GRADLE_FILE"
  git commit -m "chore: bump version to ${VERSION}"
fi

if [ "$SKIP_BUILD" = false ]; then
  if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  fi
  echo "Running unit tests and building release APK..."
  ./gradlew --no-daemon testDebugUnitTest assembleRelease
fi

if [ ! -f "$APK_PATH" ]; then
  echo "Error: APK not found at $APK_PATH" >&2
  exit 1
fi

if [ "$TAG_EXISTS" = false ]; then
  git tag -a "$TAG" -m "Stromrider ${TAG}"
fi

git push origin "$BRANCH"
git push origin "$TAG"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT
ASSET_PATH="${TMP_DIR}/${ASSET_NAME}"
cp "$APK_PATH" "$ASSET_PATH"

if gh release view "$TAG" >/dev/null 2>&1; then
  echo "Release ${TAG} already exists; uploading ${ASSET_NAME} (clobber)..."
  gh release upload "$TAG" "$ASSET_PATH" --clobber
else
  echo "Creating GitHub Release ${TAG} and uploading ${ASSET_NAME}..."
  gh release create "$TAG" "$ASSET_PATH" --title "Stromrider ${TAG}" --generate-notes
fi

echo "Done! Released ${TAG} with ${ASSET_NAME}."
