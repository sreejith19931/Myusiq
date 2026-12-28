#!/usr/bin/env bash
# =============================================================================
# Local release helper: creates and pushes the release tag.
#
# CI owns the release (.github/workflows/build.yml): pushing a v* tag builds,
# tests, lints, creates the GitHub release with both APKs and syncs
# docs/release.json. This script only does the pre-flight checks and pushes the
# tag; it never builds, uploads or edits the website itself.
#
# Usage: scripts/release.sh <version>      (for example: scripts/release.sh 2.0.9)
# =============================================================================
set -euo pipefail

version="${1#v}"
if [ -z "$version" ]; then
    echo "Usage: scripts/release.sh <version>" >&2
    exit 2
fi

cd "$(dirname "$0")/.."
TAG="v$version"

# 1. The version in gradle.properties must match the tag.
version_name=$(grep -E '^MYUSIQ_VERSION_NAME=' gradle.properties | cut -d= -f2 | tr -d '\r[:space:]')
version_code=$(grep -E '^MYUSIQ_VERSION_CODE=' gradle.properties | cut -d= -f2 | tr -d '\r[:space:]')
if [ "$version_name" != "$version" ]; then
    echo "gradle.properties has MYUSIQ_VERSION_NAME=$version_name, expected $version." >&2
    exit 1
fi

# 2. The working tree must be clean and on main.
if ! git diff --quiet || ! git diff --cached --quiet; then
    echo "Working tree has uncommitted changes. Commit or stash them first." >&2
    exit 1
fi
branch=$(git rev-parse --abbrev-ref HEAD)
if [ "$branch" != "main" ]; then
    echo "Releases are tagged from main (current branch: $branch)." >&2
    exit 1
fi

# 3. The changelog must be ready for this tag: no [Unreleased], a dated section.
if grep -q '^## \[Unreleased\]' CHANGELOG.md; then
    echo "CHANGELOG.md still has an [Unreleased] section; move the items under '$version' first." >&2
    exit 1
fi
if ! grep -q "^## \[${version}\] - " CHANGELOG.md; then
    echo "CHANGELOG.md has no dated section for $version." >&2
    exit 1
fi

# 4. The tag must not exist yet, and the version code must move forward.
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    echo "Tag $TAG already exists." >&2
    exit 1
fi
# Pass the code from the working tree: the tag does not exist yet, so the
# check cannot read gradle.properties at the tag. It still compares against
# every earlier release tag.
bash scripts/check_version_code.sh "$TAG" "$version_code"

# 5. Create and push the tag. CI does the rest.
git tag -a "$TAG" -m "Myusiq $TAG"
git push origin main
git push origin "$TAG"

echo "Tag $TAG pushed. CI is building the release:"
echo "  https://github.com/sreejith19931/Myusiq/releases/download/$TAG/Myusiq-$TAG.apk"
echo "  https://github.com/sreejith19931/Myusiq/releases/download/$TAG/Myusiq-Wear-$TAG.apk"
