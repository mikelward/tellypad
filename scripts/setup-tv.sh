#!/usr/bin/env bash
# Installs the newest Tellypad build from GitHub on a TV from a computer, over Wi-Fi with adb, and
# allows what a TV may refuse to an app that didn't come from Google Play.
#
# Usage: scripts/setup-tv.sh [--config <settings.json>] <tv-address:port> [app.apk]
#
# On the TV first: Settings > System > About > select "Android TV OS build" seven times, then
# System > Developer options > Wireless debugging. It shows the address and port. The first
# time, choose "Pair device with pairing code" there and run `adb pair` with what it shows.
#
# Run it again to update; your settings stay. Pass --config <settings.json> (exported from
# Tellypad's Copy settings to another TV screen) to copy keys, services and layout onto the TV.
# Runs on Linux and macOS with bash 3.2+, curl and adb on PATH.

set -u

APP=tv.tellypad.debug
APK_URL=https://github.com/mikelward/tellypad/releases/latest/download/tellypad-debug.apk

say() { printf '%s\n' "$*"; }
fail() { printf 'setup-tv: %s\n' "$*" >&2; exit 1; }
usage() { say "Usage: $0 [--config <settings.json>] <tv-address:port> [app.apk]"; }

config=
while [ $# -gt 0 ]; do
    case "$1" in
        -h|--help)
            usage
            exit 0
            ;;
        --config)
            [ $# -ge 2 ] || { usage; exit 2; }
            config=$2
            shift 2
            ;;
        --config=*)
            config=${1#--config=}
            shift
            ;;
        -*)
            usage
            exit 2
            ;;
        *)
            break
            ;;
    esac
done

if [ $# -lt 1 ] || [ $# -gt 2 ]; then
    usage
    exit 2
fi

target=$1
apk=${2:-}
case "$target" in
    *:*) ;;
    *) target="$target:5555" ;;
esac
if [ -n "$config" ] && [ ! -f "$config" ]; then
    fail "$config isn't there"
fi
command -v adb >/dev/null 2>&1 || fail "adb isn't installed or isn't on PATH"

if [ -z "$apk" ]; then
    folder=$(mktemp -d) || fail "couldn't make a temporary folder"
    trap 'rm -rf "$folder"' EXIT
    apk="$folder/tellypad-debug.apk"
    say "Downloading Tellypad..."
    curl -fsSL -o "$apk" "$APK_URL" || fail "couldn't download $APK_URL"
elif [ ! -f "$apk" ]; then
    fail "$apk isn't there"
fi

# Runs something on the TV. `adb shell` can succeed while the command prints an exception.
on_tv() {
    local out
    out=$(adb -s "$target" shell "$@" 2>&1 </dev/null) || { printf '%s\n' "$out"; return 1; }
    printf '%s\n' "$out" | tr -d '\r'
    case "$out" in *Exception*|*"Error:"*|*"error:"*) return 1 ;; esac
}

say "Connecting to $target..."
out=$(adb connect "$target" 2>&1)
case "$out" in
    *"connected to"*) ;;
    *) fail "couldn't connect: $out. The first time, pair with \`adb pair\` (Wireless debugging > Pair device with pairing code)." ;;
esac

say "Installing..."
out=$(adb -s "$target" install -r "$apk" 2>&1) || fail "couldn't install: $out"

# Otherwise Android prepares it only once the TV has been idle, and it's slow until then.
say "Preparing it to run fast..."
out=$(on_tv cmd package compile -m speed -f "$APP") || say "Couldn't, so it may be slow at first: $out"

skipped=0
# Android 13 and later hold these back from apps installed outside a store.
sdk=$(on_tv getprop ro.build.version.sdk) || fail "installed, but couldn't read the TV's Android version: $sdk"
if [ "$sdk" -ge 33 ] 2>/dev/null && ! out=$(on_tv appops set "$APP" ACCESS_RESTRICTED_SETTINGS allow); then
    say "Couldn't lift the limits on apps from outside a store: $out"
    skipped=1
fi

if out=$(on_tv pm grant "$APP" android.permission.READ_TV_LISTINGS); then
    say "Allowed Continue watching to show what your apps share."
else
    say "Couldn't allow what your apps share for Continue watching: $out"
    skipped=1
fi

if out=$(on_tv pm grant "$APP" android.permission.WRITE_SECURE_SETTINGS); then
    say "Allowed the headphones button to open Remotes & Accessories directly."
else
    say "Couldn't allow direct Remotes & Accessories shortcut (optional): $out"
fi

if out=$(on_tv cmd notification allow_listener "$APP/tv.tellypad.apps.PlaybackListener"); then
    say "Allowed notification access, to remember what was playing."
else
    say "Couldn't allow notification access: $out"
    skipped=1
fi

service="$APP/tv.tellypad.apps.ButtonService"
if services=$(on_tv settings get secure enabled_accessibility_services); then
    case ":$services:" in
        :null:|::) services=$service ;;
        *":$service:"*) ;;
        *) services="$services:$service" ;;
    esac
    # Quoted for the TV's own shell, which would otherwise take a $ in a service's name.
    if out=$(on_tv settings put secure enabled_accessibility_services "'$services'") &&
        out=$(on_tv settings put secure accessibility_enabled 1); then
        say "Allowed the Home and mic buttons. Turn each on in Tellypad's settings."
    else
        say "Couldn't allow the Home and mic buttons: $out"
        skipped=1
    fi
else
    # Without knowing which are on, adding one could turn the others off.
    say "Couldn't read which accessibility services are on: $services"
    skipped=1
fi

if [ -n "$config" ]; then
    on_tv am force-stop "$APP" >/dev/null 2>&1 || true
    if out=$(adb -s "$target" shell "mkdir -p /sdcard/Android/data/$APP/files && cat > /sdcard/Android/data/$APP/files/pending-settings.json" < "$config" 2>&1); then
        say "Copied settings from $config."
    else
        say "Couldn't copy settings from $config: $out"
        skipped=1
    fi
fi

out=$(on_tv am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -n "$APP/tv.tellypad.MainActivity") ||
    fail "installed, but couldn't open Tellypad: $out"
[ "$skipped" -eq 0 ] || fail "installed and opened, but some access is missing (above). Turn it on in Tellypad's settings."
say "Done. Tellypad is open on the TV."
