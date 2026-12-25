#!/usr/bin/env bash
#
# Starts the review application: the read-only API and the React UI, served together by Spring Boot from the
# committed outputs in out/ (produced from the recordings in fixtures/). No API key, no extraction, no model call.
#
#   ./start.sh                   then open http://localhost:8080
#   PORT=9090 ./start.sh         another port
#
# Builds what is missing or out of date first: the UI (npm ci, npm run build) and the backend JAR (Maven wrapper).
# A first build downloads npm and Maven dependencies; later starts need no network. Stop with Ctrl+C: the server is
# the only process left running, and it stops with it.
#
# Needs Java 21 and Node.js 22.12 or later.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$ROOT/backend/target/case-intake.jar"
UI="$ROOT/frontend"
PORT="${PORT:-8080}"

fail() {
  echo "start.sh: $*" >&2
  exit 1
}

# Prints the first of the given paths that is newer than $1, if any.
newer_than() {
  local target="$1"
  shift
  find "$@" -newer "$target" -print -quit 2>/dev/null
}

command -v java >/dev/null 2>&1 || fail "java not found on PATH; install Java 21"
java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1)"
if [ -z "$java_major" ] || [ "$java_major" -lt 21 ]; then
  fail "Java 21 or later is needed (found: ${java_major:-unknown})"
fi
command -v npm >/dev/null 2>&1 || fail "npm not found on PATH; install Node.js 22.12 or later"

# The UI: install dependencies once, then build when its sources changed.
# npm ci writes node_modules/.package-lock.json, so it shows when the installed set was last made.
if [ ! -f "$UI/node_modules/.package-lock.json" ] \
   || [ -n "$(newer_than "$UI/node_modules/.package-lock.json" "$UI/package-lock.json")" ]; then
  echo "Installing UI dependencies (npm ci)..."
  (cd "$UI" && npm ci --no-audit --no-fund) || fail "npm ci failed"
fi
if [ ! -f "$UI/dist/index.html" ] \
   || [ -n "$(newer_than "$UI/dist/index.html" "$UI/src" "$UI/index.html" "$UI/package.json" "$UI/vite.config.ts")" ]; then
  echo "Building the UI..."
  (cd "$UI" && npm run build) || fail "the UI build failed"
fi

# The backend: build when there is no JAR or its sources changed.
if [ ! -f "$JAR" ] || [ -n "$(newer_than "$JAR" "$ROOT/backend/src/main" "$ROOT/backend/pom.xml" "$ROOT/pom.xml")" ]; then
  echo "Building the backend..."
  (cd "$ROOT" && ./mvnw -q -pl backend -am package -DskipTests) || fail "the backend build failed"
fi

echo "Starting on http://localhost:$PORT  (UI at /, API at /api; Ctrl+C to stop)"
cd "$ROOT"
# exec: on Linux and macOS the server replaces this script; under Git Bash it runs as its child. Either way Ctrl+C
# in the terminal reaches the server, which shuts down gracefully. The key is removed from its environment: serving
# never calls a model. The UI is served as static files from frontend/dist,
# relative to the repository root (a relative path works the same under Git Bash on Windows).
exec env -u GEMINI_API_KEY java -jar "$JAR" serve \
  --server.port="$PORT" \
  --spring.web.resources.static-locations=file:frontend/dist/
