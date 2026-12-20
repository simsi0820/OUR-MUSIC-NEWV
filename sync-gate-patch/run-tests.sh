#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
mapfile -d '' files < <(find "$root/src" -name '*.java' -type f -print0)
if command -v javac >/dev/null 2>&1; then
  javac --release 8 -Xlint:all -d "$classes" "${files[@]}"
else
  java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:all,-options -d "$classes" "${files[@]}"
fi
java -cp "$classes" lyricsfetch.patch.SyncAwareMismatchGateTest
