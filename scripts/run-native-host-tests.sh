#!/usr/bin/env bash
# Build and run pure-C host tests for CPython JNI helpers.
# Requires host CPython >= 3.12 development headers and a C compiler.
set -euo pipefail

cd "$(dirname "$0")/.."
python_config="${PYTHON_CONFIG:-python3-config}"
build_dir="build/native-host-tests"
mkdir -p "$build_dir"

read -r -a cflags <<< "$("$python_config" --includes)"
read -r -a ldflags <<< "$("$python_config" --embed --ldflags)"

for test in exception_status_test python_execution_test; do
    "${CC:-cc}" -std=c11 -Wall -Wextra -Werror -D_GNU_SOURCE -pthread \
        "${cflags[@]}" \
        "official-cpython-runtime/src/test/c/$test.c" \
        -o "$build_dir/$test" \
        "${ldflags[@]}"

    if [[ ! -x "$build_dir/$test" || ! -s "$build_dir/$test" ]]; then
        echo "ERROR: Native host test executable is missing or empty: $build_dir/$test" >&2
        exit 1
    fi

    LD_LIBRARY_PATH="$("$python_config" --prefix)/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$build_dir/$test"
done
