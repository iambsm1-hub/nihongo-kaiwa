# 일본어 매일 회화

일본어 회화 연습 화면과, 그것을 담은 안드로이드 앱입니다.

- `index.html, yomi.js, dialogs.js, course.js, kana.js, sjpt.js`: 학습 화면과 내용. `yomi.js`는 소리를 화면의 읽는 법에 맞추는 사전
- `android/`: 앱 소스
- `release/`: 앱이 내려받는 파일. `update.json`(번호와 검사값), `app.html`(학습 화면), `nihongo-kaiwa.apk`(설치 파일)
- `work.js`: 업무 상황 코스, 비즈니스 메일, 숫자 듣기.
- `long.js`: 긴 듣기, 1분 발표.
- `acc.js`: 단어 억양. [Kanjium](https://github.com/mifunetoshiro/kanjium)(Uros O., [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/))을 UniDic 2.1.2(The UniDic Consortium, BSD)와 대조해 일치한 단어만 실었습니다. 이 목록도 CC BY-SA 4.0을 따릅니다.
- `kana.js`: 히라가나·가타카나 과정. 획순 좌표(`KV`)는 [KanjiVG](https://kanjivg.tagaini.net) (Copyright (C) 2009/2010/2011 Ulrich Apel)에서 뽑은 것으로 [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)이 적용됩니다.

숫자와 영문 글꼴은 [Schibsted Grotesk](https://github.com/schibsted/schibsted-grotesk)(Copyright 2023 The Schibsted-Grotesk Project Authors, [SIL OFL 1.1](https://scripts.sil.org/OFL))를 `index.html`에 넣어 씁니다.

## 내용만 고칠 때 (앱에 자동 반영)

1. 화면이나 내용을 고치고 `index.html` 의 `VER` 와 `BUILD` 를 올립니다. `BUILD` 가 커져야 앱이 새 내용으로 봅니다.
2. `bash android/release.sh` 를 실행합니다. 서명 열쇠는 필요 없습니다.
3. `main` 에 올립니다. 앱은 다음에 열릴 때 받습니다.

## 앱 기능을 고칠 때 (다시 설치 필요)

1. `android/AndroidManifest.xml` 의 `versionCode` 와 `versionName` 도 올립니다. 새 내용이 새 앱 기능을 꼭 필요로 하면 `android/min.txt` 를 새 `versionCode` 로 바꿉니다.
2. `android/key/` 에 서명 열쇠(`kaiwa.jks`, `password.txt`)를 넣고 `bash android/build.sh`, `bash android/release.sh` 를 실행합니다.
   같은 열쇠로 서명해야 기존 앱 위에 설치됩니다. **열쇠는 저장소에 올리지 않습니다.**

빌드에 필요한 것(우분투): JDK, `apt-get install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23`. 처음 빌드할 때 컴파일용 파일(약 140MB)을 Maven Central에서 받습니다.
