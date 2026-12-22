#!/system/bin/sh
# Hides Vector's dex2oat bind mounts from apps.
#
# Vector mounts its wrapper over /apex/com.android.art/bin/dex2oat32|64. Those mounts have to stay for the system
# (the runtime calls the wrapper), so they are not removed: KernelSU is told to unmount them inside each app process
# as zygote starts it. Every place the mounts show up must be listed, which is why they are read from the mount table:
# an APEX is mounted twice (/apex/<name> and /apex/<name>@<version>) and a mount can be stacked on another.
#
# KernelSU never unmounts for apps with root granted, for apps whose "Umount modules" is off, or for processes that
# were already running. It keeps the list in memory, so "boot" adds it again on every start.
#
# It also cannot do it for native services in isolated processes on Android 17: they come from zygote_next, which lives
# in init's own mount namespace. For those the mounts themselves have to go ("strict"): they are unmounted for the whole
# system, and dex2oat gets the one option Vector's wrapper adds (no inlining, so that hooks keep working) from a system
# property instead. The price: apps can read that property, and the option is recorded in newly compiled apps.
#
# Usage: dex2oat_hide.sh apply | boot | strict | unstrict | revert | status      (boot strict = both)
# status prints: <mounts in the system> <app processes that see one> <isolated ones among them> <checked> <names>

KSUD=/data/adb/ksud
LIST=/data/adb/q25_hotfixes/dex2oat_umount
ART=/apex/com.android.art/bin
WRAPPER=/data/adb/modules/zygisk_vector/bin
FLAGS=--inline-max-code-units=0

mounts() { awk '$5 ~ /\/dex2oat(32|64)?$/ {print $5}' /proc/1/mountinfo; }

# One line per umount needed. KernelSU ignores a path that is already listed, so the 2nd, 3rd... mount stacked on the
# same path is written with extra slashes: another string, the same place.
paths() {
  mounts | awk '{ n = seen[$0]++; s = $0; for (i = 0; i < n; i++) s = "/" s; print s }'
}

apply() {
  [ -x "$KSUD" ] || return 2
  p=$(paths)
  [ -n "$p" ] || return 3
  revert
  "$KSUD" feature set kernel_umount 1 >/dev/null 2>&1
  # Without this KernelSU assumes that nothing is mounted and skips the whole list.
  "$KSUD" kernel notify-module-mounted >/dev/null 2>&1
  bad=0
  for m in $p; do
    # Flag 2 = MNT_DETACH: also works while a process holds the file open.
    if "$KSUD" kernel umount add "$m" --flags 2 >/dev/null 2>&1; then echo "$m" >> "$LIST"; else bad=1; fi
  done
  return $bad
}

prop() {
  for r in /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop resetprop; do
    command -v "$r" >/dev/null 2>&1 && { "$r" "$@"; return; }
  done
  return 1
}

strict() {
  # The property first: from the moment the wrapper is gone, compilations must get the option from it.
  prop dalvik.vm.dex2oat-flags "$FLAGS" && [ "$(getprop dalvik.vm.dex2oat-flags)" = "$FLAGS" ] || return 4
  for m in $(mounts); do umount -l "$m" 2>/dev/null; done
  # The zygotes copied the table when they started.
  for z in $(pidof zygote64) $(pidof zygote); do
    for m in $(awk '$5 ~ /\/dex2oat(32|64)?$/ {print $5}' "/proc/$z/mountinfo"); do nsenter -t "$z" -m -- umount -l "$m" 2>/dev/null; done
  done
  [ -z "$(mounts)" ]
}

# Puts Vector's own mounts back, as its daemon left them.
unstrict() {
  [ "$(getprop dalvik.vm.dex2oat-flags)" = "$FLAGS" ] || return 0
  if [ -z "$(mounts)" ]; then
    for b in 32 64; do [ -f "$WRAPPER/dex2oat$b" ] && mount -o bind "$WRAPPER/dex2oat$b" "$ART/dex2oat$b"; done
  fi
  prop --delete dalvik.vm.dex2oat-flags
}

revert() {
  [ -f "$LIST" ] && while read -r m; do "$KSUD" kernel umount del "$m" >/dev/null 2>&1; done < "$LIST"
  # Entries added by versions up to 4.8.
  for b in 32 64; do "$KSUD" kernel umount del "/apex/com.android.art/bin/dex2oat$b" >/dev/null 2>&1; done
  rm -f "$LIST"
  return 0
}

boot() {
  rm -f "$LIST"
  i=0
  while [ -z "$(mounts)" ] && [ $i -lt 60 ]; do sleep 1; i=$((i+1)); done
  apply
  # The second of the two mounts can come a moment later.
  sleep 5
  [ "$(paths)" = "$(cat "$LIST" 2>/dev/null)" ] || apply
  [ "$1" != strict ] || strict
}

status() {
  own=$(stat -c %u /data/data/com.kgr.q25toolbox 2>/dev/null)
  grep -lE '/dex2oat(32|64)? ' /proc/[0-9]*/mountinfo 2>/dev/null | cut -d/ -f3 > /dev/.q25_dex2oat
  # Apps and isolated processes; the toolbox itself has root and always sees everything.
  ps -A -o PID,UID,NAME | awk -v own="$own" -v m="$(mounts | grep -c .)" '
    FILENAME != "-" { see[$1]; next }
    { a = $2 % 100000 }
    a < 10000 || $2 == own { next }
    { n++ }
    $1 in see { s++; if (a >= 90000) iso++; sub(/:.*/, "", $3); if (!($3 in done) && k < 6) { done[$3]; k++; names = names (k > 1 ? "," : "") $3 } }
    END { print m, s+0, iso+0, n+0, names }' /dev/.q25_dex2oat -
  rm -f /dev/.q25_dex2oat
}

case "$1" in
  apply) apply ;;
  boot) boot "$2" ;;
  strict) strict ;;
  unstrict) unstrict ;;
  revert) unstrict; revert ;;
  status) status ;;
  *) echo "usage: $0 apply|boot|strict|unstrict|revert|status"; exit 1 ;;
esac
