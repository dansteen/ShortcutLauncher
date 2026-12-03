#!/usr/bin/env bash
# Release pipeline: the only supported way to ship Direct Launcher to the
# devices. Bumps the version, builds the debug APK, commits and pushes, then
# places a versioned APK in the Dropbox deployment folder — so what sits in
# Dropbox always matches a commit that is on GitHub.
#
#   scripts/release.sh            # bump patch, build, commit, push, deploy
#   scripts/release.sh --dry-run  # run the checks and the build only; no
#                                 # version bump kept, no commit/push/deploy
#
# Overrides: DIRECTLAUNCHER_DEPLOY_DIR, JAVA_HOME, ANDROID_HOME.
set -euo pipefail

DRY_RUN=0
case "${1:-}" in
  --dry-run) DRY_RUN=1 ;;
  "") ;;
  *) echo "usage: scripts/release.sh [--dry-run]" >&2; exit 2 ;;
esac

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEPLOY_DIR="${DIRECTLAUNCHER_DEPLOY_DIR:-$HOME/Dropbox/Apps/DirectLauncher}"
GRADLE_FILE="app/build.gradle"
APK="app/build/outputs/apk/debug/app-debug.apk"

# Prefer Android Studio's bundled JBR; fall back to a userland JDK 21 tarball
# in ~/tools or Homebrew's openjdk@21.
# (`|| true`: ls exits non-zero when a candidate is missing, which is expected.)
JAVA_HOME="${JAVA_HOME:-$(ls -d \
  "$HOME/Applications/Android Studio"*.app/Contents/jbr/Contents/Home \
  "/Applications/Android Studio"*.app/Contents/jbr/Contents/Home \
  "$HOME"/tools/jdk-21*/Contents/Home \
  /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
  /usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home 2>/dev/null | head -1 || true)}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
if [ -z "$JAVA_HOME" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "ERROR: no JDK found — set JAVA_HOME to a JDK 17+ home." >&2; exit 1
fi
if [ ! -d "$ANDROID_HOME" ]; then
  echo "ERROR: no Android SDK at $ANDROID_HOME — set ANDROID_HOME." >&2; exit 1
fi
export JAVA_HOME ANDROID_HOME

cd "$REPO_DIR"
[ -f local.properties ] || echo "sdk.dir=$ANDROID_HOME" > local.properties

echo "==> Verify the working tree is committed"
if [ -n "$(git status --porcelain)" ]; then
  echo "ERROR: uncommitted changes — commit first; releases ship only committed code." >&2
  git status --short >&2
  exit 1
fi

echo "==> Verify the branch is in sync with GitHub"
BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if ! UPSTREAM="$(git rev-parse --abbrev-ref --symbolic-full-name '@{u}' 2>/dev/null)"; then
  echo "ERROR: branch '$BRANCH' has no upstream to push to." >&2; exit 1
fi
git fetch --quiet "${UPSTREAM%%/*}"
BEHIND="$(git rev-list --count "HEAD..$UPSTREAM")"
if [ "$BEHIND" -ne 0 ]; then
  echo "ERROR: '$BRANCH' is $BEHIND commit(s) behind $UPSTREAM — pull/rebase first." >&2; exit 1
fi
echo "    $BRANCH is $(git rev-list --count "$UPSTREAM..HEAD") ahead, 0 behind $UPSTREAM"

echo "==> Bump version"
OLD_NAME="$(sed -nE 's/^[[:space:]]*versionName "([0-9]+\.[0-9]+\.[0-9]+)".*/\1/p' "$GRADLE_FILE")"
OLD_CODE="$(sed -nE 's/^[[:space:]]*versionCode ([0-9]+).*/\1/p' "$GRADLE_FILE")"
if [ -z "$OLD_NAME" ] || [ -z "$OLD_CODE" ]; then
  echo "ERROR: could not read versionName/versionCode from $GRADLE_FILE." >&2; exit 1
fi
IFS=. read -r MAJ MIN PAT <<< "$OLD_NAME"
VERSION="$MAJ.$MIN.$((PAT + 1))"
CODE="$((OLD_CODE + 1))"
# Until the release commit exists, any failure (or a dry run) puts the old
# version back, so a broken build never leaves a half-made release behind.
restore_version() { git checkout --quiet -- "$GRADLE_FILE"; }
trap restore_version EXIT
sed -i '' -E \
  -e "s/^([[:space:]]*versionName )\"$OLD_NAME\"/\1\"$VERSION\"/" \
  -e "s/^([[:space:]]*versionCode )$OLD_CODE\$/\1$CODE/" "$GRADLE_FILE"
echo "    $OLD_NAME ($OLD_CODE) -> $VERSION ($CODE)"

echo "==> Build debug APK"
./gradlew --quiet --console=plain assembleDebug
echo "    $APK"

if [ "$DRY_RUN" -eq 1 ]; then
  echo "==> Dry run: would commit 'release: v$VERSION', push to $UPSTREAM and deploy"
  echo "    $DEPLOY_DIR/DirectLauncher-v$VERSION.apk"
  exit 0
fi

echo "==> Commit and push (the deployed APK always matches pushed code)"
git add "$GRADLE_FILE"
git commit --quiet -m "release: v$VERSION"
trap - EXIT
git push --quiet "${UPSTREAM%%/*}" "HEAD:${UPSTREAM#*/}"

echo "==> Deploy to $DEPLOY_DIR"
mkdir -p "$DEPLOY_DIR"
# Versioned filename so a device shows at a glance what is deployed; prior
# versions (and the pre-versioning app-debug.apk) are removed so the folder
# holds exactly one release.
rm -f "$DEPLOY_DIR"/DirectLauncher-v*.apk "$DEPLOY_DIR/app-debug.apk"
cp "$APK" "$DEPLOY_DIR/DirectLauncher-v$VERSION.apk"

echo "==> Done"
ls -lh "$DEPLOY_DIR"/*.apk
