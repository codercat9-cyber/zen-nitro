#!/usr/bin/env bash
# =============================================================================
#  Стелс-сборка Zen Nitro: то же приложение под другим именем пакета
#  (com.lumen.pad, см. app/build.gradle.kts, -Pstealth).
#
#  Кладёт APK в app/build/outputs/apk-stealth/ — оттуда их берёт
#  publish-zen.sh (ключи «<abi>-stealth» в наборе apk zen.json). Обычные APK из
#  app/build/outputs/apk/release перед сборкой откладываются и потом
#  возвращаются: стелс-сборка пишет в ту же папку.
#
#  Машина скромная (11 ГБ): только при ≥3 ГБ свободной памяти, без чужой
#  сборки Gradle рядом, с пониженным приоритетом.
#
#  Запуск:  tools/build-stealth.sh
# =============================================================================
set -euo pipefail
cd "$(dirname "$0")/.."

free_mb=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
if [ "$free_mb" -lt 3000 ]; then echo "Свободно $free_mb МБ — меньше 3 ГБ, не собираю"; exit 1; fi
# Именно JVM сборки: в командах чужих циклов ожидания тоже бывает это слово.
if pgrep -f "java.*[G]radleWrapperMain" >/dev/null; then echo "Идёт другая сборка Gradle — подождите"; exit 1; fi

REL=app/build/outputs/apk/release
OUT=app/build/outputs/apk-stealth
KEEP=$(mktemp -d)
[ -d "$REL" ] && cp -p "$REL"/*.apk "$KEEP"/ 2>/dev/null || true

restore() { rm -rf "$REL"; mkdir -p "$REL"; cp -p "$KEEP"/*.apk "$REL"/ 2>/dev/null || true; rm -rf "$KEEP"; }
trap restore EXIT

nice -n 10 ./gradlew --no-daemon -q -Pstealth :app:assembleRelease
rm -rf "$OUT"; mkdir -p "$OUT"
cp -p "$REL"/*.apk "$OUT"/
echo "Стелс-сборка готова: $OUT"
ls -1 "$OUT"
