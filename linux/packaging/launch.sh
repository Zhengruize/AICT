#!/bin/sh
# AICT Linux 启动脚本（便携目录版）
DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
exec "$DIR/lib/runtime/bin/java" \
  --enable-native-access=ALL-UNNAMED \
  -Dfile.encoding=UTF-8 \
  -cp "$DIR/lib/app/*" \
  com.aichat.terminal.gtk.MainKt "$@"
