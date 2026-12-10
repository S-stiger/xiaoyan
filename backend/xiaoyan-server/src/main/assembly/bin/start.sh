#!/usr/bin/env bash
set -e
# 切到 zip 根目录，外部 lib/ 加载依赖，config/ 与 static/ 均从根目录读取
cd "$(dirname "$0")/.."
# Windows 打 zip 会丢失 Linux 可执行位，启动时补一次（留存转码用）
if [ -f bin/ffmpeg ] && [ ! -x bin/ffmpeg ]; then chmod +x bin/ffmpeg; fi
exec java -Dloader.path=lib -jar xiaoyan-server.jar "$@"
