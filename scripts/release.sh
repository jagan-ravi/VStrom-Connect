#!/usr/bin/env bash
set -euo pipefail

# Cuts a Stromrider release by bumping versionCode/versionName in app/build.gradle.kts,
# committing, tagging vX.Y.Z, and pushing to origin to trigger .github/workflows/release.yml.
#
# Usage:
#   ./scripts/release.sh <version> [--dry-run]
# Examples:
#   ./scripts/release.sh 0.1.0
#   ./scripts/release.sh v0.2.0 --dry-run

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
  echo "Usage: $0 <version> [--dry-run]" >&2
  exit 1
fi

RAW_VERSION="$1"
VERSION="${RAW_VERSION#v}"
DRY_RUN=false
if [ "${2:-}" = "--dry-run" ]; then
  DRY_RUN=true
elif [ "$#" -eq 2 ]; then
  echo "Unknown option: $2" >&2
  exit 1
fi

if ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Error: version must be semantic (e.g. 0.1.0), got '$RAW_VERSION'" >&2
  exit 1
fi

TAG="v${VERSION}"
GRADLE_FILE="app/build.gradle.kts"
BRANCH="$(git branch --show-current)"

if [ -z "$BRANCH" ]; then
  echo "Error: detached HEAD. Checkout a branch before releasing." >&2
  exit 1
fi

if [ -n "$(git status --porcelain)" ]; then
  echo "Error: working tree is not clean. Commit or stash changes first." >&2
  exit 1
fi

if git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null; then
  echo "Error: tag ${TAG} already exists locally." >&2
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

echo "Branch:   $BRANCH"
echo "Current:  $CURRENT_NAME (versionCode $CURRENT_CODE)"
echo "Target:   $VERSION (versionCode $NEW_CODE) -> tag $TAG"
if [ "$DRY_RUN" = true ]; then
  echo "[dry-run] Would update version=${NEED_BUMP}, commit (if bumped), tag ${TAG}, and push ${BRANCH} + ${TAG}."
  exit 0
fi

if [ "$NEED_BUMP" = true ]; then
  perl -i -pe "s/versionCode = [0-9]+/versionCode = ${NEW_CODE}/; s/versionName = \"[^\"]+\"/versionName = \"${VERSION}\"/" "$GRADLE_FILE"
  git add "$GRADLE_FILE"
  git commit -m "chore: bump version to ${VERSION}"
fi

git tag -a "$TAG" -m "Stromrider ${TAG}"
git push origin "$BRANCH"
git push origin "$TAG"

echo "Released ${TAG}. GitHub Actions will build and publish the APK shortly."
