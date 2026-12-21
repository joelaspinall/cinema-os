#!/usr/bin/env bash
# Drives Cinema OS on the TV emulator with remote-control presses and saves a
# screenshot at each step. Run by .github/workflows/screenshots.yml.
set -u
OUT=screenshots
PKG=com.joelaspinall.cinemaos
mkdir -p "$OUT"

key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.6; done; }
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "$OUT/$1.png"; echo "saved $1"; }

adb install -r app/build/outputs/apk/debug/app-debug.apk

# Keys go in only when the app starts; the release build ignores them.
EXTRAS=(--es tmdb_token "$TMDB_TOKEN")
if [ -n "${OMDB_KEY:-}" ]; then EXTRAS+=(--es omdb_key "$OMDB_KEY"); fi
adb shell am start -n "$PKG/.ui.MainActivity" "${EXTRAS[@]}" > /dev/null

shot 01-home-opened 30          # give the rows time to load
key DPAD_DOWN;                 shot 02-home-first-row
key DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT; shot 03-home-along-the-row
key DPAD_DOWN DPAD_DOWN;       shot 04-home-further-down
key DPAD_DOWN DPAD_DOWN DPAD_DOWN; shot 05-home-lower-rows
key DPAD_UP;                   shot 06-home-back-up-a-row
key DPAD_CENTER;               shot 07-film-page 8
key DPAD_DOWN;                 shot 08-film-page-lower
key DPAD_DOWN DPAD_DOWN;       shot 09-film-page-bottom
key BACK;                      shot 10-back-from-film 4

# The menu: up until we reach it, then each tab in turn.
key DPAD_UP DPAD_UP DPAD_UP DPAD_UP DPAD_UP DPAD_UP DPAD_UP DPAD_UP
shot 11-menu
n=12
for name in plex netflix prime-video disney-plus hbo-max apple-tv search settings; do
  key DPAD_RIGHT DPAD_CENTER
  shot "$n-$name" 8
  n=$((n + 1))
done

# A film page opened from a service tab, and back again.
key DPAD_LEFT DPAD_CENTER DPAD_LEFT DPAD_LEFT DPAD_LEFT DPAD_LEFT DPAD_LEFT DPAD_CENTER
shot "$n-netflix-again" 8; n=$((n + 1))
key DPAD_DOWN DPAD_DOWN;       shot "$n-netflix-grid" ; n=$((n + 1))
key DPAD_CENTER;               shot "$n-netflix-film" 8; n=$((n + 1))
key BACK;                      shot "$n-netflix-back" 4

# App log, with the keys taken out, to explain anything odd in the pictures.
adb logcat -d | sed -e "s|$TMDB_TOKEN|[tmdb key]|g" ${OMDB_KEY:+-e "s|$OMDB_KEY|[omdb key]|g"} > "$OUT/logcat.txt"
exit 0
