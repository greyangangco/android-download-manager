#!/usr/bin/env bash
# Tries the app on a running emulator. Android closes the app after each test, so the last two
# also show that a download survives the app being closed.
set -uo pipefail

app=io.github.greyangangco.enginetest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
mkdir -p test-results
adb logcat -c

failed=0
for name in downloadsWithScreenOffAndSaves pausesAndResumes keepsProgressPart1 keepsProgressPart2; do
  echo "== $name"
  output=$(adb shell am instrument -w -e class "$app.DownloadTest#$name" "$app.test/androidx.test.runner.AndroidJUnitRunner")
  echo "$output"
  grep -q 'OK (1 test)' <<<"$output" || failed=1
done

adb shell input keyevent KEYCODE_WAKEUP
adb shell am start -W -n "$app/.MainActivity"
sleep 3
adb exec-out screencap -p > test-results/screen.png
adb logcat -d > test-results/logcat.txt
exit $failed
