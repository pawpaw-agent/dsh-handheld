#!/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/rust"
cargo build -p dsh-core
cargo run -p dsh-core --bin uniffi-bindgen -- generate \
  --library target/debug/libdsh_core.so \
  --language kotlin \
  --out-dir "$ROOT/android/app/src/main/java" \
  --no-format
echo "bindings generated under android/app/src/main/java/uniffi/dsh_core/"
