#!/bin/bash
# Запускати на хості. Усі дії зі swap виконує лише гостьова система без дисків.
set -euo pipefail
cd "$(dirname "$0")"
mode=${1:?legacy, modern, rebuild або recompress}
kernel=${2:?образ ядра x86_64}
busybox=${3:?статичний busybox}
shift 3
case "$mode" in
    legacy) ram=128; flags=(-DLEGACY) ;;
    modern|rebuild|recompress) ram=${RAM_MB:-192}; flags=() ;;
    *) exit 2 ;;
esac
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp/root"/{dev,proc,sys,bin,cg}
cp "$busybox" "$tmp/root/bin/busybox"
ln -s busybox "$tmp/root/bin/sh"
if [[ "$mode" == legacy || "$mode" == modern ]]; then
    gcc -static -Wall -O2 "${flags[@]}" bench.c -o "$tmp/root/bench"
fi
cp init "$tmp/root/init"
n=0
for module in "$@"; do
    printf -v path '%s/root/%03d.ko' "$tmp" "$n"
    case "$module" in
        *.xz) xzcat "$module" > "$path" ;;
        *.ko) cp "$module" "$path" ;;
        *) exit 2 ;;
    esac
    n=$((n+1))
done
(cd "$tmp/root"; find . | cpio -o -H newc) > "$tmp/initrd"
timeout 1800 qemu-system-x86_64 -nodefaults -serial stdio -display none -m "$ram" -smp 2 \
    -kernel "$kernel" -initrd "$tmp/initrd" -no-reboot \
    -append "console=ttyS0 quiet panic=1 zswap.enabled=0 bench_mode=$mode" | tee "$tmp/log"
if [[ "$mode" == rebuild || "$mode" == recompress ]]; then
    grep -q "^PASS $mode " "$tmp/log"
else
    test "$(grep -c '^PASS ' "$tmp/log")" -eq 30
fi
