#!/system/bin/sh
# Lockscreen keys via root - Q25 Toolbox
#
# Types the Q25's letter-digits (W E R / S D F / Z X C = 1..9) into the lockscreen PIN pad and, optionally,
# opens the PIN pad on Enter. Runs from /data/adb/service.d, so it also works BEFORE the first unlock after a
# boot, when the accessibility service cannot run (it is not direct-boot aware).
#
# It only OBSERVES the keyboard (getevent is read-only); it cannot swallow a key. So it injects the digit and
# leaves the raw letter to the system, which ignores letters on a PIN pad, and it leaves Enter / Delete to the
# native handling (the accessibility service, when alive, consumes Enter on the plain lockscreen itself).
#
# Never logs which digit was pressed: the log is only about the daemon's own life.

LOCK=/data/adb/.pin_keys.lock
LOG=/data/adb/.pin_keys.log
if [ -f "$LOCK" ]; then
    OLD_PID=$(cat "$LOCK" 2>/dev/null)
    if [ -n "$OLD_PID" ] && grep -q pin_keys "/proc/$OLD_PID/cmdline" 2>/dev/null; then
        exit 0
    fi
fi
echo $$ > "$LOCK"

PIN=__PIN__                  # 1: letters type digits (value at install; refreshed from the app's prefs below)
ENTER_OPENS=__ENTER_OPENS__  # 1: Enter on the plain lockscreen opens the PIN pad (same)
PREFS=/data/data/com.kgr.q25toolbox/shared_prefs/q25tweaks.xml
IS_LINEAGE=__IS_LINEAGE__    # 1: LineageOS specific handling
BACKLIGHT=/sys/class/leds/lcd-backlight/brightness
CACHE_S=2        # how long a lock-state answer is trusted
TYPED_S=15       # after this long without a digit, Enter means "open the pad" again
CRED_S=30        # how long the lock credential type is trusted

log() {
    echo "$(date '+%m-%d %H:%M:%S') $*" >> "$LOG"
    if [ "$(wc -l < "$LOG" 2>/dev/null || echo 0)" -gt 100 ]; then
        tail -n 50 "$LOG" > "$LOG.tmp" 2>/dev/null && mv "$LOG.tmp" "$LOG"
    fi
}

# The Q25 Trackpad Customizer's helper EVIOCGRABs the physical keyboard and re-emits
# its events through uinput as a virtual "Custom Q25 Keyboard": while it runs, the
# physical node stays silent, so BOTH nodes are watched and whichever delivers the
# scancode types the digit. Without the customizer only the physical node exists.
find_nodes() {
    for d in /sys/class/input/event*; do
        n=$(cat "$d/device/name" 2>/dev/null)
        if [ "$n" = "Q25_keyboard" ] || [ "$n" = "Custom Q25 Keyboard" ]; then
            echo "/dev/input/${d##*/}"
        fi
    done
}

# One dumpsys call (~55 ms) answers "keyguard up, not covered by an app, screen awake".
locked_awake() {
    s=$(dumpsys window policy 2>/dev/null)
    echo "$s" | grep -q 'INTERACTIVE_STATE_AWAKE' || return 1
    echo "$s" | grep -q '^ *showing=true' || return 1
    echo "$s" | grep -q '^ *occluded=true' && return 1
    return 0
}

# Letters must only type digits when the lock is a numeric PIN: with a password they would end up in the password
# field, and a pattern has no keys. lock_settings reports the type without any credential and also before the first
# unlock. Only PASSWORD / PATTERN / NONE block; an unknown or missing value keeps the old behaviour (type).
cred_is_pin() {
    c=$(dumpsys lock_settings 2>/dev/null | grep -m1 'CredentialType')
    case "$c" in
        *PASSWORD*|*PATTERN*|*NONE*) return 1 ;;
    esac
    return 0
}

# The daemon obeys the app's toggles itself, so switching them off ends it even when the app cannot reach root
# (a libsu shell cached before the grant). An unreadable file (credential-encrypted storage before the first
# unlock) or a missing key keeps the value installed with the script.
pref_flag() {   # $1 = pref name, $2 = current value -> new value
    v=$(grep -o "name=\"$1\" value=\"[a-z]*\"" "$PREFS" 2>/dev/null)
    case "$v" in
        *'"true"')  echo 1 ;;
        *'"false"') echo 0 ;;
        *)          echo "$2" ;;
    esac
}

# Both features off: remove the script (so it is not restarted at boot) and end the whole daemon: the main
# shell, this pipeline's subshell and getevent are all children of $$.
shutdown_if_unwanted() {
    [ "$PIN" = "0" ] && [ "$ENTER_OPENS" = "0" ] || return 0
    log "toggles off: exiting"
    rm -f "$0" "$LOCK"
    for c in $(pgrep -P $$); do kill "$c" 2>/dev/null; done
    kill $$ 2>/dev/null
    exit 0
}

log "start pin=$PIN enter_opens=$ENTER_OPENS"

while true; do
    NODES=$(find_nodes)
    if [ -z "$NODES" ]; then sleep 2; continue; fi

    lock_ok=0; lock_ts=0; typed=0; typed_ts=0; was_off=1; flags_ts=0; cred_pin=1; cred_ts=0
    # getevent prints "type code value" per line for a single device, but prefixes each
    # line with "/dev/input/eventN:" when watching several, so both shapes are parsed.
    getevent -q $NODES 2>/dev/null | while read -r a b c d; do
        case "$a" in
            *event*) t=$b; code=$c; v=$d ;;
            *)       t=$a; code=$b; v=$c ;;
        esac
        [ "$t" = "0001" ] && [ "$v" = "00000001" ] || continue

        # Which key? Anything else costs nothing, in particular no dumpsys.
        act=""
        case "$code" in
            0011) act=8 ;;  0012) act=9 ;;  0013) act=10 ;;   # W E R -> KEYCODE_1..3
            001f) act=11 ;; 0020) act=12 ;; 0021) act=13 ;;   # S D F -> 4..6
            002c) act=14 ;; 002d) act=15 ;; 002e) act=16 ;;   # Z X C -> 7..9
            001c|0060) act=ENTER ;;
            *) continue ;;
        esac
        # Toggles may have changed since install: re-read them at most every CACHE_S seconds.
        now=$(date +%s)
        if [ $((now - flags_ts)) -gt $CACHE_S ]; then
            PIN=$(pref_flag pin_input_enabled "$PIN")
            ENTER_OPENS=$(pref_flag lockscreen_enter_opens_pin "$ENTER_OPENS")
            flags_ts=$now
            shutdown_if_unwanted
        fi
        if [ "$act" = "ENTER" ]; then
            [ "$ENTER_OPENS" = "1" ] || continue
        else
            [ "$PIN" = "1" ] || continue
        fi

        # Screen off: nothing to do, and the next key must re-check the lock state.
        if [ -r "$BACKLIGHT" ] && [ "$(cat "$BACKLIGHT" 2>/dev/null)" = "0" ]; then
            lock_ok=0; was_off=1; typed=0
            continue
        fi

        if [ "$was_off" = "1" ] || [ $((now - lock_ts)) -gt $CACHE_S ]; then
            if locked_awake; then lock_ok=1; else lock_ok=0; typed=0; fi
            lock_ts=$now; was_off=0
        fi
        [ "$lock_ok" = "1" ] || continue
        [ $((now - typed_ts)) -gt $TYPED_S ] && typed=0

        if [ "$act" = "ENTER" ]; then
            # Enter after digits submits the PIN (native); with none typed on plain lockscreen it opens the pad.
            if [ "$typed" = "0" ]; then
                s=$(dumpsys window policy 2>/dev/null)
                if echo "$s" | grep -q '^ *showing=true'; then
                    cmd window dismiss-keyguard >/dev/null 2>&1
                fi
            fi
            lock_ts=0   # Enter may unlock: look again next time
        else
            # Digits only go to a PIN pad: re-check the credential type at most every CRED_S seconds.
            if [ $((now - cred_ts)) -gt $CRED_S ]; then
                if cred_is_pin; then cred_pin=1; else cred_pin=0; fi
                cred_ts=$now
            fi
            [ "$cred_pin" = "1" ] || continue
            if [ "$IS_LINEAGE" = "1" ]; then
                # The accessibility service is only alive after the first unlock (credential-encrypted storage
                # available); from then on it clicks the keys itself. Before that, only this daemon can type.
                # sys.user.0.ce_available is empty on newer Lineage builds, so also accept a readable prefs file:
                # it is only readable once credential-encrypted storage is unlocked (same moment the service runs).
                if [ "$(getprop sys.user.0.ce_available)" = "true" ] || [ -r "$PREFS" ]; then
                    : # Handled by Q25AccessibilityService with direct node click
                else
                    case "$act" in
                        8) input tap 278 301 >/dev/null 2>&1 ;;
                        9) input tap 359 301 >/dev/null 2>&1 ;;
                        10) input tap 441 301 >/dev/null 2>&1 ;;
                        11) input tap 278 372 >/dev/null 2>&1 ;;
                        12) input tap 359 372 >/dev/null 2>&1 ;;
                        13) input tap 441 372 >/dev/null 2>&1 ;;
                        14) input tap 278 444 >/dev/null 2>&1 ;;
                        15) input tap 359 444 >/dev/null 2>&1 ;;
                        16) input tap 441 444 >/dev/null 2>&1 ;;
                        *) input keyevent "$act" >/dev/null 2>&1 ;;
                    esac
                fi
            else
                input keyevent "$act" >/dev/null 2>&1
            fi
            typed=1; typed_ts=$now
        fi
    done
    # getevent ended: the keyboard node went away (driver reload, uevent remove/add). Find it again.
    sleep 1
done
