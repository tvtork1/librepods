set -x
mkdir -p out
P=me.kavishdevar.librepods
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 3; done
adb root; sleep 5; adb wait-for-device
adb shell getprop ro.build.version.release
adb shell locksettings set-disabled true
adb shell input keyevent 82
adb install -g test.apk
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
U=$(adb shell stat -c %u /data/data/$P | tr -d '\r')
cat > s.xml <<'X'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="onboarding_complete" value="true" />
<boolean name="connection_successful" value="true" />
<boolean name="show_bottom_sheet_popup" value="false" />
</map>
X
adb shell mkdir -p /data/data/$P/shared_prefs
adb push s.xml /data/data/$P/shared_prefs/settings.xml
adb shell chown -R $U:$U /data/data/$P/shared_prefs
adb shell restorecon -R /data/data/$P
adb logcat -c
adb shell am start -n $P/.MainActivity
sleep 12
shot(){ adb exec-out screencap -p > out/$1.png; }
dump(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull /sdcard/u.xml out/$1.xml >/dev/null; }
# center of the node whose text/desc matches
pos(){ python3 - "$1" "$2" <<'PY'
import re,sys
s=open(sys.argv[1]).read()
for n in re.findall(r'<node [^>]*>',s):
    if re.search(r'(text|content-desc)="(%s)"'%sys.argv[2],n):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])))
        print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
}
shot 1_main; dump 1_main
XY=$(pos out/1_main.xml '􀍟|settings|Settings'); echo "settings at: $XY"
adb shell input tap ${XY:-980 200}
sleep 3; shot 2_settings; dump 2_settings
XY=$(pos out/2_settings.xml 'Bottom sheet popup'); echo "toggle at: $XY"
set -- $XY
adb shell input tap 960 $2
sleep 2; shot 3_popup; adb shell dumpsys window windows | grep -E "Window #|librepods|mAttrs" | head -40 > out/windows.txt
sleep 2; shot 4_popup
adb shell cat /data/data/$P/shared_prefs/settings.xml
adb shell input keyevent HOME; sleep 12
adb shell am broadcast -a $P.cross_device_island; sleep 2; shot 5_island
adb shell pidof $P
adb logcat -d -v time > out/logcat.txt
adb logcat -b crash -d > out/crash.txt
grep -iE "Popup|AirPodsService|IslandWindow|VideoView|MediaPlayer|BadToken" out/logcat.txt | tail -60
cat out/crash.txt
exit 0
