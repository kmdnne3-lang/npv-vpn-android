#!/bin/sh
# Wrapper: prefers the local Gradle 8.13 install, falls back to PATH.
GRADLE_BIN=""
if [ -x /home/z/my-project/tools/gradle-8.13/bin/gradle ]; then
    GRADLE_BIN=/home/z/my-project/tools/gradle-8.13/bin/gradle
elif command -v gradle >/dev/null 2>&1; then
    GRADLE_BIN=gradle
else
    echo "gradle 8.13 not found" >&2
    exit 1
fi
exec "$GRADLE_BIN" "$@"
