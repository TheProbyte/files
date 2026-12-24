#!/usr/bin/env bash
# Opens each screen of a debug build over made-up files on an emulator and saves a screenshot.
# Usage: screens.sh <debug.apk> <out dir>
set -u
A="$ANDROID_HOME/platform-tools/adb"
P=com.theprobyte.files
APK="$1"; OUT="$2"
mkdir -p "$OUT"
"$A" install -r "$APK"
for k in window_animation_scale transition_animation_scale animator_duration_scale; do "$A" shell settings put global "$k" 0; done
"$A" shell svc power stayon true
"$A" shell settings put system screen_off_timeout 2147483647
"$A" shell settings put secure lockscreen.disabled 1 || true
"$A" shell locksettings set-disabled true || true
wake() {
  "$A" shell input keyevent KEYCODE_WAKEUP || true
  "$A" shell wm dismiss-keyguard || true
  "$A" shell input keyevent 82 || true
}
wake
"$A" logcat -c
# The log as it happens (kept even if the emulator dies part way).
"$A" logcat -v time > "$OUT/live.txt" 2>&1 &

# The emulator gone (it sometimes dies): say where, and stop rather than wait for it forever.
# The emulator's own start-up can restart adb under us ("error: closed", "device offline"): reconnect first.
revive() {
  for i in 1 2 3 4 5 6; do
    [ "$(timeout 15 "$A" get-state 2>/dev/null)" = "device" ] && return 0
    timeout 20 "$A" reconnect offline > /dev/null 2>&1 || true
    sleep 5
    [ "$(timeout 15 "$A" get-state 2>/dev/null)" = "device" ] && return 0
    timeout 20 "$A" kill-server > /dev/null 2>&1 || true
    timeout 20 "$A" start-server > /dev/null 2>&1 || true
    timeout 60 "$A" wait-for-device || true
  done
  return 1
}
alive() {
  revive || true
  if [ "$(timeout 15 "$A" get-state 2>/dev/null)" != "device" ]; then
    echo "::error::The emulator stopped answering before $1."
    tail -60 "$OUT/live.txt"
    exit 1
  fi
}

shot() {
  alive "$1"
  wake
  "$A" shell am start -n $P/.MainActivity --es shot "$1" > /dev/null
  sleep "${2:-4}"
  timeout 30 "$A" exec-out screencap -p > "$OUT/$1.png"
  echo "shot $1"
}

# What went wrong, if anything did.
crashes() {
  "$A" logcat -d -b crash > "$OUT/crashes.txt" || true
  "$A" logcat -d | grep -E "AndroidRuntime|FATAL|$P" | tail -300 > "$OUT/log.txt" || true
  "$A" shell run-as $P cat files/crash.txt >> "$OUT/crashes.txt" 2>/dev/null || true
  cat "$OUT/crashes.txt"
}

# First open, before All files access is allowed: the welcome.
sleep 10
alive first_open
"$A" logcat -v time >> "$OUT/live.txt" 2>&1 &
"$A" shell appops set --uid $P MANAGE_EXTERNAL_STORAGE default || true
# With a shot named, so the hooks switch to the plain fade the emulator's software graphics can draw.
"$A" shell am start -n $P/.MainActivity --es shot first_open > /dev/null
sleep 6
timeout 30 "$A" exec-out screencap -p > "$OUT/first_open.png"
echo "shot first_open"
"$A" shell am force-stop $P

# Allowed, as if the switch on Android's page was turned on.
"$A" shell appops set --uid $P MANAGE_EXTERNAL_STORAGE allow
"$A" shell am start -n $P/.MainActivity --es shot home > /dev/null
sleep 6

# The tour: everything opened and closed in turn at normal animation speed, the main thread timed per frame
# (tour.txt). Started by hand with shots "tour", it's all that runs.
tour() {
  local how="${1:-tour}"
  alive tour
  wake
  for k in window_animation_scale transition_animation_scale animator_duration_scale; do "$A" shell settings put global "$k" 1; done
  "$A" shell am start -n $P/.MainActivity --es shot "$how" > /dev/null
  for i in $(seq 1 90); do sleep 2; "$A" logcat -d -s CrateTour | grep -q "tour done" && break; done
  "$A" logcat -d -s CrateTour:I | sed 's/^.*CrateTour: //' > "$OUT/tour.txt" || true
  cat "$OUT/tour.txt"
  # tour_trace: each step's sampled methods (files/trace/NN.trace, named in steps.txt), for reading off the phone.
  if [ "$how" = tour_trace ]; then
    mkdir -p "$OUT/trace"
    for f in $("$A" shell run-as $P ls files/trace | tr -d '\r'); do "$A" exec-out run-as $P cat "files/trace/$f" > "$OUT/trace/$f"; done
  fi
}

# Android's "View downloads" (its Downloads notification): Crate's Download folder, over home.
view_downloads() {
  alive view_downloads
  wake
  "$A" shell am start -a android.intent.action.VIEW_DOWNLOADS -n $P/.MainActivity --es shot view_downloads > /dev/null
  sleep 5
  timeout 30 "$A" exec-out screencap -p > "$OUT/view_downloads.png"
  echo "shot view_downloads"
}

# A long copy: its line and Stop in Crate, then with Crate out of sight its line in the shade; then stopped.
copy_shade() {
  "$A" shell pm grant $P android.permission.POST_NOTIFICATIONS || true
  shot copy_going 8
  "$A" shell input keyevent KEYCODE_HOME
  sleep 3
  "$A" shell cmd statusbar expand-notifications || true
  sleep 3
  timeout 30 "$A" exec-out screencap -p > "$OUT/copy_shade.png"
  echo "shot copy_shade"
  "$A" shell dumpsys activity services $P | grep -E "CopyService|isForeground|foregroundId" | head -5 || true
  "$A" shell cmd statusbar collapse || true
  shot copy_stop 4
}

# An SD card plugged in (the emulator's virtual one).
plug_in() {
  "$A" shell sm set-virtual-disk true || true
  sleep 8
  disk=$("$A" shell sm list-disks | tr -d '\r' | head -1)
  echo "disk: $disk"
  if [ -n "$disk" ]; then "$A" shell sm partition "$disk" public || true; sleep 10; fi
  "$A" shell sm list-volumes all || true
}

# Only the screens asked for (SHOTS="home menu"), each given the longest wait any needs.
if [ -n "${SHOTS:-}" ]; then
  case " $SHOTS" in *" drive"*|*" back"*) plug_in ;; esac
  for s in $SHOTS; do case "$s" in tour|tour_trace) tour "$s" ;; view_downloads) view_downloads ;; copy_shade) copy_shade ;; *) shot "$s" 6 ;; esac; done
  crashes
  exit 0
fi
for s in welcome home menu recent recent_menu recent_back_30 recent_back_12 recent_back_3 photos_back_12 photos documents phone downloads camera_grid folder_menu file_menu trail new_folder empty nested picking pick_more rename_many pick_own sort_flip dates pinch_half pinch_grid carrying copied place place_in clash dragging home_carry moved_show moved_shown zip_menu zip_inside unzipped search search_results search_none search_filter search_kinds own_sort home_pinned folder_search photo photo_next photo_hold photo_more crop cropped pdf text text_edit text_saved music music_plain music_cant home_music save saved save_words trash_empty trash trash_loading trash_menu scroll_bar room room_full home_full details show_in settings settings_search settings_look settings_feel settings_updates settings_drive gdrive_home gdrive gdrive_folder gdrive_menu gdrive_carry settings_help wall wall_look; do
  shot "$s"
done
# Room's apps (made up: the emulator has none of its own), with and without Usage access, and one's menu.
for s in apps apps_ask apps_menu; do shot "$s" 6; done
# Tidy up: its cards, then reviews (copies as big pictures and as lines; chat media; old screenshots with one
# changed to stay; a burst with every one set to go, said plainly; a copy held open full size).
shot zip_photo 7
for s in tidy tidy_end tidy_copies tidy_lines tidy_chat tidy_shots tidy_bursts tidy_keep tidy_look tidy_view; do shot "$s" 7; done
# One by one: a card pulled towards the trash, and the end with everything decided.
for s in tidy_swipe tidy_swipe_tall tidy_swipe_end; do shot "$s" 9; done
# A video playing in Crate, then paused a little way in (its slider and times showing).
shot video_playing 5
shot video 8
shot video_swipe 7
# Opened from another app ("Open with" Crate): a photo only that app could read (copied), its menu and details,
# a PDF that's on the phone (read where it is), and a zip (over Download, where Unzip puts what's in it).
for s in outside_photo outside_more outside_details outside_pdf outside_zip; do shot "$s" 7; done
view_downloads
copy_shade
# Home pulled down with a real swipe: everything lower, the kinds nearer the thumb.
shot home 4 > /dev/null
"$A" shell input swipe 540 520 540 1500 450
sleep 2
timeout 30 "$A" exec-out screencap -p > "$OUT/home_low.png"
echo "shot home_low"
# An SD card plugged in (the emulator's virtual one): its chip on home, and its folder.
plug_in
for s in drive_home drive drive_place drive_photos backup backed_up; do shot "$s" 6; done
# The person's own phone: a bigger screen at a bigger size, words a little bigger (saved as big_*).
"$A" shell wm size 1344x2992 || true
"$A" shell wm density 480 || true
"$A" shell settings put system font_scale 1.15 || true
sleep 3
for s in tidy tidy_end tidy_keep photo_hold; do
  [ -f "$OUT/$s.png" ] && mv "$OUT/$s.png" "$OUT/$s.keep"
  shot "$s" 7
  mv "$OUT/$s.png" "$OUT/big_$s.png" || true
  [ -f "$OUT/$s.keep" ] && mv "$OUT/$s.keep" "$OUT/$s.png"
done
# As on a Pixel: gesture navigation, and Tidy up flicked to its end with a finger (not scrolled by code).
"$A" shell cmd overlay enable com.android.internal.systemui.navbar.gestural || true
sleep 4
"$A" shell am start -n $P/.MainActivity --es shot tidy > /dev/null
sleep 8
for i in 1 2 3 4; do "$A" shell input swipe 670 2300 670 500 150; sleep 1; done
sleep 2
timeout 30 "$A" exec-out screencap -p > "$OUT/big_tidy_flung.png"; echo "shot big_tidy_flung"
# The same with every card All tidy (a tidy phone), flicked to its end.
"$A" shell am start -n $P/.MainActivity --es shot tidy_alltidy > /dev/null
sleep 8
timeout 30 "$A" exec-out screencap -p > "$OUT/big_alltidy.png"
for i in 1 2 3 4; do "$A" shell input swipe 670 2300 670 500 150; sleep 1; done
sleep 2
timeout 30 "$A" exec-out screencap -p > "$OUT/big_alltidy_flung.png"; echo "shot big_alltidy_flung"
# Dragged slowly with a finger, as a person reads (a fling reached the end even when a drag couldn't).
"$A" shell am start -n $P/.MainActivity --es shot tidy_alltidy > /dev/null
sleep 8
for i in 1 2 3; do "$A" shell input swipe 670 2200 670 1200 2500; sleep 1; done
sleep 2
timeout 30 "$A" exec-out screencap -p > "$OUT/big_alltidy_dragged.png"; echo "shot big_alltidy_dragged"
"$A" shell cmd overlay disable com.android.internal.systemui.navbar.gestural || true
"$A" shell cmd overlay enable com.android.internal.systemui.navbar.threebutton || true
"$A" shell wm size reset || true
"$A" shell wm density reset || true
"$A" shell settings put system font_scale 1.0 || true
sleep 3
for s in ${EXTRA_SHOTS:-}; do shot "$s"; done

# How smooth it is: frame times while things move, at normal animation speed.
for k in window_animation_scale transition_animation_scale animator_duration_scale; do "$A" shell settings put global "$k" 1; done
: > "$OUT/frames.txt"
measure() {
  local name="$1"; shift
  "$A" shell dumpsys gfxinfo $P reset > /dev/null
  "$@"
  sleep 1
  {
    echo "== $name"
    "$A" shell dumpsys gfxinfo $P | grep -E "Total frames rendered|Janky frames|percentile" | head -8
  } >> "$OUT/frames.txt"
}
tour
# The skies while they move (home's bands, Room's tank rising, the trash's specks), caught part way, with their frames.
sky() {
  "$A" shell am start -n $P/.MainActivity --es shot "$1" > /dev/null; sleep "$2"
  timeout 30 "$A" exec-out screencap -p > "$OUT/sky_$1.png"; echo "shot sky_$1"
  sleep 2
}
measure sky_home sky home 3
measure sky_room sky room 2
measure sky_trash sky trash 3
open_settings() { "$A" shell am start -n $P/.MainActivity --es shot settings > /dev/null; sleep 3; }
measure settings_open open_settings
# A folder growing out of its row, over the Phone folder.
open_folder() { "$A" shell am start -n $P/.MainActivity --es shot nested > /dev/null; sleep 4; }
measure folder_open open_folder
# Scrolling the camera's photos as a grid, pictures arriving.
scroll_grid() {
  "$A" shell am start -n $P/.MainActivity --es shot camera_grid > /dev/null; sleep 3
  "$A" shell input swipe 540 1700 540 500 250; sleep 1; "$A" shell input swipe 540 500 540 1700 250; sleep 1
}
measure grid_scroll scroll_grid
# Holding a row: the dock turning into the picking row, and back again when picking ends (Back), recorded
# to look at frame by frame.
hold_row() {
  "$A" shell am start -n $P/.MainActivity --es shot downloads > /dev/null; sleep 3
  "$A" shell screenrecord --time-limit 7 --bit-rate 12000000 /sdcard/hold.mp4 &
  local rec=$!
  sleep 1
  "$A" shell input swipe 540 720 540 720 900
  sleep 2
  "$A" shell input keyevent 4
  wait $rec || true
  "$A" pull /sdcard/hold.mp4 "$OUT/hold.mp4" || true
}
measure pick_hold hold_row
# Two fingers pinching the camera's lines into the grid, recorded.
pinch_run() {
  "$A" shell screenrecord --time-limit 5 --bit-rate 12000000 /sdcard/pinch.mp4 &
  local rec=$!
  "$A" shell am start -n $P/.MainActivity --es shot pinch_run > /dev/null
  wait $rec || true
  "$A" pull /sdcard/pinch.mp4 "$OUT/pinch.mp4" || true
}
measure pinch pinch_run
# One by one with a real finger: a card swiped to the trash, the next kept, recorded.
swipe_run() {
  "$A" shell am start -n $P/.MainActivity --es shot tidy_one > /dev/null
  sleep 5
  "$A" shell screenrecord --time-limit 6 --bit-rate 12000000 /sdcard/swipe.mp4 &
  local rec=$!
  sleep 1
  "$A" shell input swipe 760 1100 160 1160 260
  sleep 1.5
  "$A" shell input swipe 300 1100 980 1060 260
  wait $rec || true
  "$A" pull /sdcard/swipe.mp4 "$OUT/swipe.mp4" || true
}
measure one_by_one swipe_run
# A real finger swiping to the next photo, then to the next video: the words fade with it, nothing jumps.
viewer_run() {
  "$A" shell am start -n $P/.MainActivity --es shot photo > /dev/null
  sleep 4
  "$A" shell screenrecord --time-limit 4 --bit-rate 12000000 /sdcard/photo_swipe.mp4 &
  local rec=$!
  sleep 0.5
  "$A" shell input swipe 900 1200 250 1200 350
  wait $rec || true
  "$A" pull /sdcard/photo_swipe.mp4 "$OUT/photo_swipe.mp4" || true
  "$A" shell am start -n $P/.MainActivity --es shot video_playing > /dev/null
  sleep 5
  "$A" shell screenrecord --time-limit 6 --bit-rate 12000000 /sdcard/video_swipe.mp4 &
  rec=$!
  sleep 0.5
  "$A" shell input swipe 250 1100 900 1100 350
  wait $rec || true
  "$A" pull /sdcard/video_swipe.mp4 "$OUT/video_swipe.mp4" || true
}
measure viewer_swipe viewer_run
# Tidy up's held button: what's going thrown into the bin, recorded (last: it really moves them).
toss_run() {
  "$A" shell am start -n $P/.MainActivity --es shot tidy_toss > /dev/null
  sleep 3
  "$A" shell screenrecord --time-limit 7 --bit-rate 12000000 /sdcard/toss.mp4 &
  local rec=$!
  wait $rec || true
  "$A" pull /sdcard/toss.mp4 "$OUT/toss.mp4" || true
}
measure toss toss_run
for k in window_animation_scale transition_animation_scale animator_duration_scale; do "$A" shell settings put global "$k" 0; done
cat "$OUT/frames.txt"

crashes
