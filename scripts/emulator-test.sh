#!/usr/bin/env bash
# Tries the app on a running emulator with real downloads. The tests run in order: each one
# continues the large download the previous one left paused.
set -uo pipefail

app=io.github.greyangangco.enginetest
failed=0

saved() { adb shell run-as "$app" cat files/download.json | jq -r "$1"; }

# Passes if the download moves on in a new process within the given number of seconds.
continues_after() {
  local old=$1 seconds=$2 before pid now
  before=$(saved .downloaded)
  for _ in $(seq "$seconds"); do
    pid=$(adb shell pidof "$app")
    now=$(saved .downloaded)
    if [[ -n $pid && $pid != "$old" && $now -gt $before ]]; then
      echo "PASS: continued, $before -> $now bytes"
      return
    fi
    sleep 1
  done
  echo "FAIL: did not continue. $(saved 'del(.resumeData)')"
  failed=1
}

mkdir -p test-results
adb logcat -G 16M
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
timeout 90 adb shell 'until dumpsys connectivity | grep -q "WIFI.*VALIDATED"; do sleep 2; done' \
  || echo "Wi-Fi is not ready"

for name in downloadsWithScreenOffAndSaves pausesAndResumes pausesFromNotification \
  continuesAfterLosingWifi keepsProgressPart1 keepsProgressPart2; do
  echo "== $name"
  output=$(adb shell am instrument -w -e class "$app.DownloadTest#$name" "$app.test/androidx.test.runner.AndroidJUnitRunner")
  echo "$output"
  grep -q 'OK (1 test)' <<<"$output" || failed=1

  if [[ $name == keepsProgressPart1 ]]; then
    # The end of a test kills the app but keeps its job, as Android does when memory runs low.
    adb shell input keyevent KEYCODE_SLEEP
    echo "== app killed by Android, screen off"
    continues_after none 90
    pid=$(adb shell pidof "$app")
    echo "== app killed again"
    adb shell su 0 kill -9 "$pid"
    # Android decides how long to wait after repeated interruptions; 94 seconds has been seen.
    continues_after "$pid" 240
    pid=$(adb shell pidof "$app")
    echo "== app killed a third time, then opened"
    adb shell su 0 kill -9 "$pid"
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
    adb shell am start -n "$app/.MainActivity"
    continues_after "$pid" 20
    # Unlike the above, this also cancels the job. Some phones do it when an app is swiped away.
    pid=$(adb shell pidof "$app")
    echo "== app shut down completely, then opened"
    adb shell am force-stop "$app"
    sleep 2
    adb shell am start -n "$app/.MainActivity"
    continues_after "$pid" 20
    saved '"lastClosed: " + (.lastClosed // "MISSING")'
  fi
done

adb shell input keyevent KEYCODE_WAKEUP
adb shell am start -W -n "$app/.MainActivity"
sleep 3
adb exec-out screencap -p > test-results/screen.png
adb logcat -d > test-results/logcat.txt
exit $failed
