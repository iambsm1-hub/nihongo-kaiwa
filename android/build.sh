#!/bin/bash
# 필요: aapt zipalign apksigner dalvik-exchange android-sdk-platform-23, JDK
set -e
cd "$(dirname "$0")"; J=/usr/lib/android-sdk/platforms/android-23/android.jar
# 알람에 쓰는 새 기능을 컴파일할 때만 필요한 안드로이드 14 클래스
A34=${A34:-android34.jar}; [ -f "$A34" ] || curl -sSfo "$A34" https://repo1.maven.org/maven2/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar
rm -rf out; mkdir -p out/classes out/assets out/dex
cp boot.html out/assets/index.html
# 학습 화면을 파일 하나로 묶는다. 인터넷 글꼴은 빼고 음성 연결부(app.js)를 넣는다
python3 pack.py ../index.html out/assets/app.html
N=$(sed -nE 's/.*const VER="[^"]+", BUILD=([0-9]+);.*/\1/p' ../index.html); [ -n "$N" ]
cp -r res out/res
# 업데이트 주소는 update-url.txt에 적는다(끝에 / 포함). 비어 있으면 자동 업데이트를 하지 않는다
echo "<?xml version=\"1.0\" encoding=\"utf-8\"?><resources><string name=\"update_url\">$(cat update-url.txt)</string><integer name=\"content\">$N</integer></resources>" > out/res/values/update.xml
mkdir -p out/gen; aapt package -f -m -J out/gen -M AndroidManifest.xml -S out/res -I $A34
javac -nowarn -source 8 -target 8 -bootclasspath "$A34:$J" -d out/classes src/kr/kaiwa/daily/*.java out/gen/kr/kaiwa/daily/R.java 2>&1 | { grep -v -i "picked\|warning" || true; }
[ -f out/classes/kr/kaiwa/daily/Alarm.class ]
dalvik-exchange --dex --min-sdk-version=24 --output=out/dex/classes.dex out/classes
aapt package -f -M AndroidManifest.xml -S out/res -A out/assets -I $A34 -F out/raw.apk
(cd out/dex && aapt add ../raw.apk classes.dex >/dev/null)
zipalign -f 4 out/raw.apk out/aligned.apk
apksigner sign --ks key/kaiwa.jks --ks-pass file:key/password.txt --out kaiwa.apk out/aligned.apk
apksigner verify --verbose kaiwa.apk
