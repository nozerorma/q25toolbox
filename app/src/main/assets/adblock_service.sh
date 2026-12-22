#!/system/bin/sh
# Fallback mount for the compiled hosts file, only for phones where nothing mounts modules.
#
# Mounting module files is the job of the metamodule installed in the root manager (or of the manager itself, on
# Magisk), each in its own way. Only KernelSU without a metamodule mounts nothing from a module's system/ tree; there,
# and only there, this bind-mounts the module's hosts file over the live path late in boot.
MODDIR=${0%/*}
HOSTS="$MODDIR/system/etc/hosts"
LIVE=/system/etc/hosts

# Already overlaid by the root manager: nothing to do.
grep -q 'Systemless Hosts by the' "$LIVE" 2>/dev/null && exit 0
# A metamodule is in charge: leave it to it. A module installed since the last boot shows up after a reboot.
[ -e /data/adb/metamodule ] && [ ! -f /data/adb/metamodule/disable ] && exit 0
# Module disabled/removed, or nothing compiled yet.
[ -f "$MODDIR/disable" ] && exit 0
[ -f "$MODDIR/remove" ] && exit 0
[ -f "$HOSTS" ] || exit 0

# netd resolves names through this file; it can only read it with the label system files have.
chcon u:object_r:system_file:s0 "$HOSTS" 2>/dev/null
chmod 644 "$HOSTS" 2>/dev/null
mount --bind "$HOSTS" "$LIVE"
