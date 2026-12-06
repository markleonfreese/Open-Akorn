#!/usr/bin/env bash
set -euo pipefail
set +x

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if ! command -v java >/dev/null 2>&1; then
  echo "A JDK 17 or newer is required to build locally." >&2
  exit 2
fi
java_version="$(java -version 2>&1 | awk -F '"' '/version/ { print $2; exit }')"
java_major="${java_version%%.*}"
if [[ ! "$java_major" =~ ^[0-9]+$ || "$java_major" -lt 17 ]]; then
  echo "A JDK 17 or newer is required to build locally (detected '${java_version:-unknown}')." >&2
  exit 2
fi

read -r -p "Owner keystore path: " OPEN_AKORN_DEBUG_STORE_FILE
if [[ "$OPEN_AKORN_DEBUG_STORE_FILE" == "~"/* ]]; then
  OPEN_AKORN_DEBUG_STORE_FILE="$HOME/${OPEN_AKORN_DEBUG_STORE_FILE:2}"
elif [[ "$OPEN_AKORN_DEBUG_STORE_FILE" != /* ]]; then
  OPEN_AKORN_DEBUG_STORE_FILE="$(cd "$(dirname "$OPEN_AKORN_DEBUG_STORE_FILE")" && pwd)/$(basename "$OPEN_AKORN_DEBUG_STORE_FILE")"
fi

if [[ -z "$OPEN_AKORN_DEBUG_STORE_FILE" || ! -f "$OPEN_AKORN_DEBUG_STORE_FILE" ]]; then
  echo "Keystore file not found." >&2
  exit 2
fi
read -r -s -p "Keystore password: " OPEN_AKORN_DEBUG_STORE_PASSWORD
printf '\n'
read -r -p "Key alias: " OPEN_AKORN_DEBUG_KEY_ALIAS
read -r -s -p "Key password: " OPEN_AKORN_DEBUG_KEY_PASSWORD
printf '\n'
if [[ -z "$OPEN_AKORN_DEBUG_STORE_PASSWORD" || -z "$OPEN_AKORN_DEBUG_KEY_ALIAS" || -z "$OPEN_AKORN_DEBUG_KEY_PASSWORD" ]]; then
  echo "All keystore values are required." >&2
  exit 2
fi

export OPEN_AKORN_DEBUG_STORE_FILE
export OPEN_AKORN_DEBUG_STORE_PASSWORD
export OPEN_AKORN_DEBUG_KEY_ALIAS
export OPEN_AKORN_DEBUG_KEY_PASSWORD
trap 'unset OPEN_AKORN_DEBUG_STORE_FILE OPEN_AKORN_DEBUG_STORE_PASSWORD OPEN_AKORN_DEBUG_KEY_ALIAS OPEN_AKORN_DEBUG_KEY_PASSWORD' EXIT

cd "$repo_root/android"
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug
printf '\nOwner-signed preview: %s/android/app/build/outputs/apk/debug/app-debug.apk\n' "$repo_root"
