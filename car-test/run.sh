#!/bin/bash
# Starts a car emulator, installs the published Kana Cards, plays it and saves pictures in out/.
mkdir -p out; exec > >(tee out/log.txt) 2>&1
export ANDROID_AVD_HOME=$HOME/avd; mkdir -p $ANDROID_AVD_HOME
S=$ANDROID_HOME/cmdline-tools/latest/bin
yes | $S/sdkmanager --licenses > /dev/null
$S/sdkmanager --list 2>/dev/null | grep -i automotive | awk '{print $1}' | sort -u
IMG=${IMG:-$($S/sdkmanager --list 2>/dev/null | grep -oE 'system-images;android-[0-9a-z-]+;android-automotive;x86_64' | sort -uV | tail -1)}
echo "image: $IMG"
$S/sdkmanager "emulator" "platform-tools" "$IMG" > /dev/null
$S/avdmanager list device -c | grep -i auto
echo no | $S/avdmanager create avd -n car -k "$IMG" -d automotive_1080p_landscape --force || exit 1
$ANDROID_HOME/emulator/emulator -avd car -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -memory 4096 > out/emulator.txt 2>&1 &
export PATH=$ANDROID_HOME/platform-tools:$PATH
timeout 90 adb wait-for-device || { cat out/emulator.txt; exit 1; }
for i in $(seq 100); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 4; done
[ "$(timeout 10 adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "did not boot"; tail -30 out/emulator.txt; exit 1; }
sleep 25
echo "booted: $(adb shell getprop ro.build.version.release) user $(adb shell am get-current-user) size $(adb shell wm size)"
shot() { adb exec-out screencap -p > "out/$1.png"; echo "shot $1"; }
dump() { adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb pull /sdcard/u.xml "out/$1.xml" > /dev/null 2>&1; }
# tap <name>: taps the middle of the first thing whose text or label is exactly that.
tap() {
  dump tap
  local at=$(python3 - "$1" <<'P'
import re,sys
import xml.etree.ElementTree as E
try: root=E.parse('out/tap.xml')
except Exception: sys.exit()
for n in root.iter('node'):
    if sys.argv[1] in (n.get('text'), n.get('content-desc')):
        a,b,c,d=map(int,re.findall(r'\d+',n.get('bounds'))); print((a+c)//2,(b+d)//2); break
P
)
  echo "tap $1: ${at:-not found}"; [ -n "$at" ] && adb shell input tap $at
}
gh release download latest -p KanaCards.apk -D /tmp --clobber
adb install -r -g /tmp/KanaCards.apk
shot 01-home
adb shell am start --user current -a android.car.intent.action.MEDIA_TEMPLATE -e android.car.intent.extra.MEDIA_COMPONENT com.matt.kanacards/com.matt.kanacards.PlayerService
sleep 12; shot 02-opened; dump 02-opened
tap "Flash cards"; sleep 4; shot 03-list; dump 03-list
tap "Kanji and words"; sleep 3
now() { adb shell dumpsys media_session | grep -A20 "package=com.matt.kanacards" | grep -oE "state=[A-Z]+\([0-9]\)|description=.*" | tr '\n' ' '; echo " <- $1"; }
now start; shot 05-start
adb shell input tap 713 471; sleep 1; now next; shot 05-next
adb shell input tap 713 471; sleep 1; now next2; shot 05-next2
adb shell input tap 367 471; sleep 1; now back; shot 05-back
adb shell input tap 540 471; sleep 1; now pause; shot 05-pause
sleep 8; now "8 s later"
adb shell input tap 540 471; sleep 1; now play; shot 05-play
adb shell dumpsys media_session | grep -A25 -i kana | head -60
adb logcat -d | grep -iE "kanacards|AndroidRuntime" | tail -60
