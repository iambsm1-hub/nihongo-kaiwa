# 일본어 매일 회화

일본어 회화 연습 화면과, 그것을 담은 안드로이드 앱입니다.

- `index.html, yomi.js, dialogs.js, course.js, kana.js, sjpt.js`: 학습 화면과 내용. `yomi.js`는 소리를 화면의 읽는 법에 맞추는 사전
- `android/`: 앱 소스
- `release/`: 앱이 내려받는 파일. `update.json`(번호와 검사값), `app.html`(학습 화면), `nihongo-kaiwa.apk`(설치 파일)
- `kana.js`: 히라가나·가타카나 과정. 획순 좌표(`KV`)는 [KanjiVG](https://kanjivg.tagaini.net) (Copyright (C) 2009/2010/2011 Ulrich Apel)에서 뽑은 것으로 [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)이 적용됩니다.

## 내용만 고칠 때 (앱에 자동 반영)

1. 화면이나 내용을 고치고 `index.html` 의 `VER` 와 `BUILD` 를 올립니다. `BUILD` 가 커져야 앱이 새 내용으로 봅니다.
2. `bash android/release.sh` 를 실행합니다. 서명 열쇠는 필요 없습니다.
3. `main` 에 올립니다. 앱은 다음에 열릴 때 받습니다.

## 앱 기능을 고칠 때 (다시 설치 필요)

1. `android/AndroidManifest.xml` 의 `versionCode` 와 `versionName` 도 올립니다. 새 내용이 새 앱 기능을 꼭 필요로 하면 `android/min.txt` 를 새 `versionCode` 로 바꿉니다.
2. `android/key/` 에 서명 열쇠(`kaiwa.jks`, `password.txt`)를 넣고 `bash android/build.sh`, `bash android/release.sh` 를 실행합니다.
   같은 열쇠로 서명해야 기존 앱 위에 설치됩니다. **열쇠는 저장소에 올리지 않습니다.**

빌드에 필요한 것(우분투): JDK, `apt-get install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23`. 처음 빌드할 때 컴파일용 파일(약 140MB)을 Maven Central에서 받습니다.

## 일본어 실시간 통역 (별도 아티팩트)

`tongyeok/index.html` 은 claude.ai 아티팩트 [일본어 실시간 통역](https://claude.ai/artifact/3qtqpXEVoPqVTC7sqXkgYH)의 원본 사본입니다. 안드로이드 앱에는 들어가지 않습니다.

1. 고치기 전에 아티팩트의 최신 버전을 다시 읽어 이 파일과 비교합니다. 다른 곳에서 고친 내용이 있으면 먼저 옮겨 옵니다.
2. `tongyeok/index.html` 을 고치고 스크립트 문법을 검사합니다.
3. 같은 아티팩트(slug `1705ed47-6305-49c1-a138-1d8dd32438aa`)에 새 버전으로 게시합니다. 저장소에 올리는 것만으로는 페이지가 바뀌지 않습니다.
4. 마이크·번역·공유는 claude.ai 안에서만 동작하므로, 게시한 뒤 실제 페이지에서 확인합니다.
