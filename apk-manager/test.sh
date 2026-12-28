#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
javac --release 8 -Xlint:-options -d "$scratch" "$root/src/Rules.java" "$root/test/RulesTest.java"
java -cp "$scratch" com.yinyangeq.apkmanager.RulesTest
echo "For the screens and main flows on an emulator, run: python3 apk-manager/test/screens.py"
