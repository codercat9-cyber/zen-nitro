#!/bin/bash
# Сборка SPARK-библиотеки libzenspark.so (щит + броня) под три ABI Android
# и проверочной программы zen-shield для ПК.
#
#   tools/build.sh            — всё: доказательство, .so для Android, программа для ПК
#   tools/build.sh android    — только .so (кладёт в app/src/main/jniLibs/*/)
#   tools/build.sh host       — только программа для ПК (build/host/zen-shield)
#   tools/build.sh prove      — только gnatprove
#
# Нужны: GNAT FSF 16 (родной, aarch64-elf, arm-eabi), gnatprove, NDK r25.
# Пути берутся из окружения: GNAT_NATIVE, GNAT_A64, GNAT_ARM, GNATPROVE, NDK_BIN.
# Среда исполнения Ada не нужна: код собран без неё (gnat.adc), всё внешнее
# берётся из libc цели.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
T=${SPARK_TC:-/media/new_volume/spark-toolchain}
GNAT_NATIVE=${GNAT_NATIVE:-$(ls -d $T/cache/toolchains/gnat_native_* | head -1)/bin}
GPRBUILD=${GPRBUILD:-$(ls -d $T/cache/toolchains/gprbuild_* | head -1)/bin}
GNAT_A64=${GNAT_A64:-$(ls -d $T/tc/gnat-aarch64-elf-* | head -1)/bin}
GNAT_ARM=${GNAT_ARM:-$(ls -d $T/tc/gnat-arm-elf-* | head -1)/bin}
GNATPROVE=${GNATPROVE:-$(ls -d $T/tc/gnatprove-* | head -1)/bin}
NDK_BIN=${NDK_BIN:-$HOME/Android/Sdk/ndk/25.1.8937393/toolchains/llvm/prebuilt/linux-x86_64/bin}
JNI="$ROOT/../app/src/main/jniLibs"
what=${1:-all}

UNITS="zen_types.ads zen_store.ads zen_plat.adb zen_sys.adb zen_wire.adb zen_armor.adb zen_shield.adb zen_jni.adb"
COMMON=(-c -O2 -gnatp -gnatn -gnat2022 -gnatwa -gnatwJ -gnatwe -fPIC -ffunction-sections -fdata-sections
        -fno-common -fno-strict-aliasing "--RTS=$ROOT/rts" "-gnatec=$ROOT/gnat.adc")

abi() {  # abi <выход> <nm> <objcopy> <компилятор и флаги...>
  local out=$1; shift
  mkdir -p "$(dirname "$out")"
  tools/gen-abi.sh tools/abi.c "$out" "$@"
}

compile() {  # compile <каталог> <gcc> <платформа> <флаги...>
  local dir=$1 gcc=$2 plat=$3; shift 3
  mkdir -p "$dir/obj"
  for u in $UNITS; do
    local src
    if [ -f "src/$u" ]; then src="$ROOT/src/$u"; else src="$ROOT/src-$plat/$u"; fi
    (cd "$dir/obj" && "$gcc" "${COMMON[@]}" "$@" -I"$ROOT/src" -I"$ROOT/src-$plat" -I"$dir/abi" "$src")
  done
}

android_abi() {  # android_abi <abi> <clang-target> <gcc> <флаги...>
  local abi=$1 target=$2 gcc=$3; shift 3
  local dir="$ROOT/build/$abi"
  rm -rf "$dir/obj"
  abi "$dir/abi/zen_abi.ads" "$NDK_BIN/llvm-nm" "$NDK_BIN/llvm-objcopy" "$NDK_BIN/clang" --target=$target -O0
  compile "$dir" "$gcc" android "$@"
  cat > "$dir/exports.map" <<'EOF'
{ global: Java_com_zen_blaster_core_Spark_*; zen_armor_install; zen_armor_sigsys_count;
  zen_armor_last_syscall; zen_armor_file_limit; zen_shield_run; local: *; };
EOF
  "$NDK_BIN/clang" --target=$target -shared -o "$dir/libzenspark.so" "$dir"/obj/*.o \
    -llog -Wl,-soname,libzenspark.so -Wl,--gc-sections -Wl,--no-undefined \
    -Wl,-z,max-page-size=16384 -Wl,-z,noexecstack -Wl,--version-script="$dir/exports.map"
  "$NDK_BIN/llvm-strip" --strip-unneeded "$dir/libzenspark.so"
  mkdir -p "$JNI/$abi"
  cp "$dir/libzenspark.so" "$JNI/$abi/libzenspark.so"
  echo "  $abi: $(stat -c %s "$dir/libzenspark.so") байт"
}

prove() {
  abi "$ROOT/build/abi-host/zen_abi.ads" nm objcopy cc -O0
  PATH="$GNATPROVE:$GNAT_NATIVE:$GPRBUILD:$PATH" gnatprove -P zen_prove.gpr \
    -u zen_wire.adb zen_shield.adb < /dev/null
}

android() {
  echo "Сборка libzenspark.so:"
  android_abi arm64-v8a aarch64-linux-android24 "$GNAT_A64/aarch64-elf-gcc" -ffixed-x18
  android_abi armeabi-v7a armv7a-linux-androideabi24 "$GNAT_ARM/arm-eabi-gcc" \
    -march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16 -mthumb -fno-short-enums
  android_abi x86_64 x86_64-linux-android24 "$GNAT_NATIVE/gcc"
}

host() {
  local dir="$ROOT/build/host"
  rm -rf "$dir/obj"
  abi "$dir/abi/zen_abi.ads" nm objcopy cc -O0
  UNITS="$UNITS" compile "$dir" "$GNAT_NATIVE/gcc" host
  (cd "$dir/obj" && "$GNAT_NATIVE/gcc" "${COMMON[@]}" -I"$ROOT/src" -I"$ROOT/src-host" -I"$dir/abi" "$ROOT/test/zen_main.adb")
  cc -o "$dir/zen-shield" "$dir"/obj/*.o -Wl,--gc-sections -lpthread
  echo "  ПК: $dir/zen-shield"
}

case $what in
  prove) prove ;;
  android) android ;;
  host) host ;;
  all) prove; android; host ;;
  *) echo "использование: $0 [all|prove|android|host]"; exit 2 ;;
esac
