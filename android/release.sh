#!/bin/bash
# 앱이 내려받을 파일을 release/ 에 만든다. 새로 빌드한 kaiwa.apk가 있으면 설치 파일도 바꾼다
set -e
cd "$(dirname "$0")"; mkdir -p ../release
python3 pack.py ../index.html ../release/app.html
[ -f kaiwa.apk ] && cp kaiwa.apk ../release/nihongo-kaiwa.apk
# 설치 파일이 그대로면 앱 번호도 그대로 둔다
[ -f kaiwa.apk ] && sed -nE 's/.*versionCode="([0-9]+)" android:versionName="([^"]+)".*/\1 \2/p' AndroidManifest.xml > ../release/apk.txt
read -r C V < ../release/apk.txt
N=$(sed -nE 's/.*const VER="[^"]+", BUILD=([0-9]+);.*/\1/p' ../index.html); [ -n "$N" ]
SHA=$(sha256sum ../release/app.html | cut -d' ' -f1)
echo "{\"n\":$N,\"sha\":\"$SHA\",\"min\":$(cat min.txt),\"apk\":$C,\"apkVer\":\"$V\"}" > ../release/update.json
cat ../release/update.json
