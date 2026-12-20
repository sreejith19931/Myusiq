#!/usr/bin/env bash
# =============================================================================
# DEPRECATED — do not use for a release.
# The GitHub workflow (.github/workflows/build.yml) owns the release now: a
# pushed v* tag builds, tests, creates the release, verifies the assets and
# syncs docs/release.json with scripts/update_website.py. This script still
# edits docs/main.js, calls Windows-only aapt.exe/apksigner.bat paths and does
# not update docs/release.json, so a run from the laptop can skip the CI checks
# and the site sync. Kept only as a reference for the version-code scheme.
# =============================================================================
# Myusiq release pipeline (legacy)
#
# One command does the whole release:
#   ./scripts/release.sh 1.8.2
#
# Steps:
#   1. Pre-flight checks (clean git tree, keystore present, no unpushed work)
#   2. Bump versionName/versionCode in gradle.properties
#   3. Date the [Unreleased] CHANGELOG section (or accept --notes-file)
#   4. Bump the website release data (docs/main.js RELEASE object)
#   5. Build signed phone + Wear APKs (release variants)
#   6. Verify badging + signature
#   7. Commit, tag vX, push main + tag to BOTH remotes
#  8. Verify the APK download URL is live
#
# One route only: this script tags and pushes, and CI owns the GitHub release
# and its APK upload on that tag. Play is uploaded by hand for closed testers.
#
# Flags:
#   --dry-run       Do everything except commit, push and tag
#   --notes-file F  Use the given markdown file as the release notes body
#                   instead of the CHANGELOG's [Unreleased] section
# =============================================================================
set -euo pipefail

DRY_RUN=0
NOTES_FILE=""
VERSION=""
for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=1 ;;
    --notes-file) NOTES_FILE="__next_arg__" ;;
    --notes-file=*) NOTES_FILE="${arg#*=}" ;;
    *) if [ "$NOTES_FILE" = "__next_arg__" ]; then NOTES_FILE="$arg"; else VERSION="$arg"; fi ;;
  esac
done
if [ -z "$VERSION" ]; then
  echo "Usage: ./scripts/release.sh <version> [--dry-run] [--notes-file file.md]" >&2
  exit 1
fi
if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "Version must look like 1.8.2" >&2; exit 1
fi

cd "$(dirname "$0")/.."
ROOT="$(pwd)"
TAG="v$VERSION"
CODE="${VERSION//./}"          # 1.8.2 -> 182 (placeholder; real scheme below)
# Version code scheme: MMMmmpp  (major*10000 + minor*100 + patch)
MAJOR=$(echo "$VERSION" | cut -d. -f1)
MINOR=$(echo "$VERSION" | cut -d. -f2)
PATCH=$(echo "$VERSION" | cut -d. -f3)
VERSION_CODE=$((MAJOR * 10000 + MINOR * 100 + PATCH))
BUILD_TOOLS="${ANDROID_HOME:-}/build-tools/37.0.0"
[ -d "$BUILD_TOOLS" ] || BUILD_TOOLS="/c/Users/Sreejith/AppData/Local/Android/Sdk/build-tools/37.0.0"

say() { printf '\n\033[1;36m==>\033[0m %s\n' "$*"; }
run() { if [ "$DRY_RUN" = 1 ]; then say "DRY-RUN skip: $*"; else "$@"; fi; }

# ---- optional env file ------------------------------------------------------
[ -f "$HOME/.myusiq_release_env" ] && . "$HOME/.myusiq_release_env"

# ---- 1. pre-flight ----------------------------------------------------------
say "Pre-flight checks"
git diff --quiet || { echo "Uncommitted changes present — commit or stash first." >&2; exit 1; }
git diff --cached --quiet || { echo "Staged changes present — commit first." >&2; exit 1; }
[ -f keystore.properties ] || { echo "keystore.properties missing — cannot sign." >&2; exit 1; }
git fetch origin --tags --quiet 2>/dev/null || true
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  echo "Tag $TAG already exists locally — refusing to double-release." >&2; exit 1
fi
BRANCH=$(git rev-parse --abbrev-ref HEAD)
[ "$BRANCH" = "main" ] || { echo "Must release from main (on: $BRANCH)" >&2; exit 1; }

# ---- 2. version bump --------------------------------------------------------
say "Bumping version to $VERSION (code $VERSION_CODE)"
python - "$VERSION" "$VERSION_CODE" <<'EOF'
import io, re, sys
version, code = sys.argv[1], sys.argv[2]
p = 'gradle.properties'
s = io.open(p, encoding='utf-8').read()
s = re.sub(r'MYUSIQ_VERSION_NAME=.*', 'MYUSIQ_VERSION_NAME=' + version, s)
s = re.sub(r'MYUSIQ_VERSION_CODE=.*', 'MYUSIQ_VERSION_CODE=' + code, s)
io.open(p, 'w', encoding='utf-8', newline='\n').write(s)
EOF

# ---- 3. changelog -----------------------------------------------------------
say "Dating the changelog entry"
TODAY=$(date +%Y-%m-%d)
python - "$VERSION" "$TODAY" "$NOTES_FILE" <<'EOF'
import io, re, sys
version, today, notes_file = sys.argv[1], sys.argv[2], sys.argv[3]
p = 'CHANGELOG.md'
s = io.open(p, encoding='utf-8').read()
if notes_file != '':
    body = io.open(notes_file, encoding='utf-8').read().rstrip() + '\n'
    entry = '\n## [%s] - %s\n\n%s' % (version, today, body)
    # insert right after the intro paragraph, before the first release section
    m = re.search(r'^(All notable[^\n]*\n)', s, re.M)
    idx = m.end() if m else 0
    first_release = s.find('\n## [', idx)
    if first_release == -1:
        first_release = len(s)
    s = s[:first_release] + entry + s[first_release:]
elif '## [Unreleased]' in s:
    s = s.replace('## [Unreleased]', '## [%s] - %s' % (version, today), 1)
else:
    sys.exit('ERROR: no [Unreleased] section in CHANGELOG.md — pass --notes-file instead')
io.open(p, 'w', encoding='utf-8', newline='\n').write(s)
EOF

# ---- 4. website release data ------------------------------------------------
say "Bumping website (docs/main.js) to $TAG"
python - "$TAG" "$VERSION" <<'EOF'
import io, re, sys
tag, version = sys.argv[1], sys.argv[2]
p = 'docs/main.js'
s = io.open(p, encoding='utf-8').read()
s = s.replace("version: '1.7.0',", "version: '%s'," % version)  # legacy fallback
s = re.sub(r"version: '[\d.]+',", "version: '%s'," % version, s, count=1)
s = re.sub(r"apkUrl: '[^']*'", "apkUrl: 'https://github.com/sreejith19931/Myusiq/releases/download/%s/Myusiq-%s.apk'" % (tag, tag), s, count=1)
s = re.sub(r"notesUrl: '[^']*'", "notesUrl: 'https://github.com/sreejith19931/Myusiq/releases/tag/%s'" % tag, s, count=1)
io.open(p, 'w', encoding='utf-8', newline='\n').write(s)
EOF

# ---- 5. build ---------------------------------------------------------------
say "Building signed APKs (this takes a couple of minutes)"
[ "$DRY_RUN" = 1 ] || ./gradlew :app:assembleRelease :wear:assembleRelease -q
# Each flavour has its own output folder (play/, sideload/) since the channel
# split, so the old apk/release path is not written any more. Find the file.
APP_APK="$(find app/build/outputs/apk -name 'app-*-release.apk' | sort | head -1)"
WEAR_APK="$(find wear/build/outputs/apk -name 'wear-*-release.apk' | sort | head -1)"
if [ -z "$APP_APK" ] || [ -z "$WEAR_APK" ]; then
  echo "Release APK not found under app/build/outputs/apk or wear/build/outputs/apk." >&2
  exit 1
fi

# ---- 6. verify --------------------------------------------------------------
say "Verifying APKs"
if [ "$DRY_RUN" = 0 ]; then
  for apk in "$APP_APK" "$WEAR_APK"; do
    BADGE=$("$BUILD_TOOLS/aapt.exe" dump badging "$apk" 2>/dev/null | grep -m1 '^package')
    echo "  $apk -> ${BADGE:0:100}"
    echo "$BADGE" | grep -q "versionName='$VERSION'" || { echo "  ✗ wrong versionName!" >&2; exit 1; }
    echo "$BADGE" | grep -q "versionCode='$VERSION_CODE'" || { echo "  ✗ wrong versionCode!" >&2; exit 1; }
    "$BUILD_TOOLS/apksigner.bat" verify "$apk" || { echo "  ✗ signature invalid!" >&2; exit 1; }
  done
fi

if [ "$DRY_RUN" = 1 ]; then
  say "DRY-RUN complete — nothing was committed, pushed, tagged or uploaded"
  git checkout -- gradle.properties CHANGELOG.md docs/main.js 2>/dev/null || true
  exit 0
fi

# ---- 7. commit, tag, push ---------------------------------------------------
say "Committing + tagging $TAG"
git add gradle.properties CHANGELOG.md docs/main.js
git commit -m "Release v$VERSION ($VERSION_CODE)"
git tag -a "$TAG" -m "Myusiq v$VERSION"
say "Pushing main + $TAG to origin"
git push origin main "$TAG"

# ---- 8. verify the download link -------------------------------------------------------------
say "Verifying the download URL"
sleep 3
HTTP=$(curl -s -o /dev/null -w "%{http_code}" -L --max-time 60 -r 0-999 \
  "https://github.com/$REPO/releases/download/$TAG/Myusiq-$TAG.apk")
[ "$HTTP" = "200" ] || [ "$HTTP" = "206" ] || echo "  ⚠ download URL returned $HTTP (may need a minute to propagate)"
echo "  download URL -> HTTP $HTTP"

say "✅ Release $TAG complete"
echo "   Release: https://github.com/$REPO/releases/tag/$TAG"
