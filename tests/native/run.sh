#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
output=$(mktemp -d)
trap 'rm -rf "$output"' EXIT
${CXX:-c++} -std=c++17 -Wall -Wextra -Wno-unused-function -pthread \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -Itests/native/include tests/native/pbx_test.cpp \
  app/src/main/cpp/g711.cpp app/src/main/cpp/md5.cpp -o "$output/pbx_test"
"$output/pbx_test"
${CXX:-c++} -std=c++17 -Wall -Wextra \
  -fsanitize=address,undefined -fno-omit-frame-pointer \
  -Iapp/src/main/cpp tests/native/dtmf_test.cpp app/src/main/cpp/dtmf_goertzel.cpp \
  -o "$output/dtmf_test"
"$output/dtmf_test"
