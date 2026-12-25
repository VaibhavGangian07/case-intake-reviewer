#!/usr/bin/env bash
#
# Rebuilds out/ from the recorded model exchanges in fixtures/, the documents and a catalog. Strict replay: no API
# key, no network, no model call. A document without a usable recording fails the run; nothing falls back to a live
# call.
#
#   ./replay.sh                  replay with the committed catalog (catalog/field_catalog.json)
#   ./replay.sh path/to/cat.json replay the same recordings against another catalog
#
# With another catalog every recorded value is checked against it: a value it rejects, and a field the recordings
# do not cover, come out "unknown" with a note that says why; a field it removed is left out. The committed catalog
# file is not touched. out/ and out-meta/ are rewritten either way (git restore out out-meta undoes a trial run).
#
# Needs Java 21. The first run builds the backend with the Maven wrapper, which downloads Maven and the
# dependencies once; later runs reuse the build and need no network.
#
# Exit status: 0 all documents replayed; 1 at least one failed; 2 a usage or setup error.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$ROOT/backend/target/case-intake.jar"

fail() {
  echo "replay.sh: $*" >&2
  exit 2
}

if [ "$#" -gt 1 ]; then
  fail "usage: ./replay.sh [catalog.json]"
fi

catalog_args=()
if [ "$#" -eq 1 ]; then
  [ -f "$1" ] || fail "catalog file not found: $1"
  # Absolute, so it means the same file whatever the pipeline's working directory.
  catalog="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
  catalog_args=("--catalog=$catalog")
  echo "Catalog: $catalog"
else
  echo "Catalog: catalog/field_catalog.json (committed)"
fi

command -v java >/dev/null 2>&1 || fail "java not found on PATH; install Java 21"
java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1)"
if [ -z "$java_major" ] || [ "$java_major" -lt 21 ]; then
  fail "Java 21 or later is needed (found: ${java_major:-unknown})"
fi

# Build the backend when there is no JAR yet, or its sources changed since it was built.
if [ ! -f "$JAR" ] || [ -n "$(find "$ROOT/backend/src/main" "$ROOT/backend/pom.xml" "$ROOT/pom.xml" -newer "$JAR" -print -quit)" ]; then
  echo "Building the backend (first run downloads Maven and dependencies)..."
  (cd "$ROOT" && ./mvnw -q -pl backend -am package -DskipTests) || fail "the backend build failed"
fi

echo "Replaying the recorded extractions into out/ (no key, no network)..."
cd "$ROOT"
set +e
# The key is removed from the environment, so even a mistake could not make a live call.
env -u GEMINI_API_KEY java -jar "$JAR" pipeline --mode=replay --include-stretch ${catalog_args[@]+"${catalog_args[@]}"}
status=$?
set -e

case "$status" in
  0) echo "Done: out/ rebuilt from fixtures/." ;;
  1) echo "replay.sh: some documents could not be replayed; see the messages above and out-meta/<id>.json." >&2 ;;
  *) echo "replay.sh: the pipeline stopped with exit status $status; see the messages above." >&2 ;;
esac
exit "$status"
