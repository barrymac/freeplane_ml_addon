#!/usr/bin/env bash
# Complete, headless build → package → (optional) install+restart cycle.
#
#   tools/headless-build.sh              # build + package only
#   tools/headless-build.sh --install    # also install and restart Freeplane
#
# The full gradle build is the path: compile, tests, add-on script compilation
# against the real Freeplane installation, then packageAddon. The devtools
# release script runs with -DnonInteractive=true (build.gradle), so packaging
# needs no GUI dialogs.
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAVA_21="${FREEPLANE_JAVA_HOME:-${JAVA_21_HOME:-$HOME/.sdkman/candidates/java/21.0.7-tem}}"
export FREEPLANE_HOME="${FREEPLANE_HOME:-$HOME/bin/freeplane-1.13.5}"

VERSION="$(sed -n 's/^version=//p' "$REPO_ROOT/version.properties")"
[ -n "$VERSION" ] || { echo "version.properties has no version" >&2; exit 1; }

# 1. Full build: compile, test, compileAddonScripts, packageAddon (headless).
JAVA_HOME="$JAVA_21" "$REPO_ROOT/gradlew" build packageAddon --console=plain

# 2. Keep a root copy for release uploads and as the next structural template.
PACKAGE="$REPO_ROOT/build/addon/LLM-AddOn-${VERSION}.addon.mm"
[ -f "$PACKAGE" ] || { echo "packageAddon did not produce $PACKAGE" >&2; exit 1; }
cp "$PACKAGE" "$REPO_ROOT/"

if [ "${1:-}" = "--install" ]; then
  "$REPO_ROOT/tools/install-and-restart.sh" "$PACKAGE"
else
  echo "headless build complete (use --install to install and restart)"
fi
