#!/bin/bash
# gen.sh <cc-command...> -- превращает abi.c в Ada-спецификацию Zen_Abi.
# Константы берутся из настоящих заголовков цели: смещения структур bionic
# и glibc различаются (addrinfo, tcp_info, sigaction), угадывать их нельзя.
set -e
src=$1; out=$2; nm=$3; objcopy=$4; shift 4
tmp=$(mktemp -d)
"$@" -c "$src" -o $tmp/a.o
$objcopy -O binary --only-section=.rodata $tmp/a.o $tmp/ro.bin
{
echo "--  Создано tools/gen-abi.sh из настоящих заголовков цели. Руками не править."
echo "package Zen_Abi with Pure is"
$nm -S --defined-only $tmp/a.o | awk '$4 ~ /^zk_/ {print $1, $4}' | sort | while read off name; do
  v=$(od -An -t d8 -j $((16#$off)) -N 8 $tmp/ro.bin | tr -d ' ')
  n=${name#zk_}
  printf '   %-18s : constant := %s;\n' "$n" "$v"
done
echo "end Zen_Abi;"
} > "$out"
rm -rf $tmp
