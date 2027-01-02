#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
node "${SCRIPT_DIR}/sync-wear-session-core.mjs" --check
node "${SCRIPT_DIR}/build-huawei-watch-stage.mjs" "$@"
