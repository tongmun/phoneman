# 통문 · PhoneMan Android

용골 v1.2.1의 통문 OpenAPI·AsyncAPI 계약, Kotlin 생성기, Android Keystore와 사용자 진입점을 사용한다. 앱은 수집 사실만 지정 수신자에게 보고한다. 통화 녹음이나 업무 분류는 수행하지 않는다.

## 빌드

인접한 tongmun 저장소에서 명세를 가져온다. 새 출력 경로를 지정한다. 통문 서버 코드를 폰에 넣지 않는다. Gradle 빌드 대상은 생성한 Android 앱이다.

```sh
bash generate.sh /tmp/phoneman-new
cd /tmp/phoneman-new/artifacts/android/cli
gradle assembleDebug
```

JDK 17, Android SDK 36, Gradle 8.13을 쓴다. Android 13 이상에서 수집한다. 용골 생성기가 사용자 매니페스트 병합을 제공하지 않아 생성 후 debug·release 공통 오버레이를 복사한다. 배포 서명은 별도다.

## 권한과 대상

통문 연결을 누르고 같은 호스트의 브라우저에서 코드 확인 후 승인한다. 실제 통문 서버에서 phoneman 키에 아래 발행 권한을 부여하고 수신자별 구독과 ACL을 확인해야 한다. 기기마다 키가 다르다. 업로드와 발행 모두 HTTPS 또는 WSS의 Bearer 인증을 쓴다. 입력은 설치 직후 전부 꺼져 있다. 항목별로 켜고 Android 권한을 허용한 뒤 발생한 자료만 수집한다.

| 주제 | 매니페스트 application의 meta-data 이름 | 자료 |
|---|---|---|
| phoneman.photo.created | phoneman.imageRecipient | file_id, MIME, 바이트 수 |
| phoneman.recording.created | phoneman.talkRecipient | file_id, MIME, 바이트 수 |
| phoneman.sms.received | phoneman.talkRecipient | 발신번호, 문자 본문 |

운영 매니페스트에는 수신자가 없다. 허가된 토문 이름을 배포 전에 android:value에 명시한다. 미지정·연결 해제·권한 회수 시 발행을 멈춘다. 대기 중 수신자나 인증키가 바뀌어도 기존 자료를 다른 대상으로 넘기지 않는다. 이 경우 보류 자료의 수동 복구가 필요하다. 문자는 비밀번호·인증번호를 포함할 수 있으므로 대상 신뢰와 수집 동의를 확인한다. 앱 내 연결 해제와 서버 키 폐기는 별개다.

## 처리 범위

* MediaStore 기본 내부 공유 볼륨의 생성 세대를 기록한다. 기본 카메라 계열 허용 목록과 DCIM/Camera 또는 Pictures 루트를 함께 확인한다. Download와 Screenshots, 카메라 경로로 직접 복사한 파일은 제외한다. 일부 제조사 카메라는 별도 검증이 필요하다.
* 통화 녹음은 Recordings/Call, Recordings/Call Recordings, Recordings/Calls, Call 바로 아래의 공개 오디오만 감지한다. IS_PENDING 해제 후 3초 간격 크기·해시 재확인으로 쓰는 중인 파일을 미룬다. 긴 쓰기 중단과 제조사 전용 비공개 저장소는 보장하지 않는다.
* SMS_RECEIVED로 일반 수신 문자를 수집한다. 과거 문자·MMS·RCS·OS가 보호하는 인증 문자는 대상에서 빠질 수 있다. Google Play SMS 정책 및 제조사 권한은 실기기 검증이 필요하다.
* JobScheduler가 미디어 변경을 감지하고 주기적으로 재확인한다. OS 절전·백그라운드 제한에 따라 지연될 수 있다. 강제 종료 중에는 수신되지 않으며 사용자가 앱을 다시 열어야 한다.
* SQLite 대기 자료는 Keystore AES-GCM으로 암호화하고 파일 사본은 앱 내부 noBackupFilesDir에 보관한다. 파일 자체에 앱 수준 추가 암호화는 없다. 접수 확인 후 사본과 큐 본문을 비우고 중복 방지 ID를 남긴다. 무관한 재복사 파일까지 해시로 합치지 않는다. 1GiB 초과는 보류한다. 실제 상한과 보존은 통문 권한 및 설정에 따른다.
* 1MiB 단위 업로드와 offset 재개 후 /ws로 같은 ID의 report를 보낸다. 오류 시 JobScheduler의 지수 지연을 사용한다. 서버가 영구 거절한 작업도 대기 중이므로 설정을 점검한다.

## 격리 시험

새 출력 사본만 사용한다. 시험 서버는 가상 승인, 해시 기반 키 확인, 업로드 offset·SHA-256 검증, 1MiB 지점 503 주입과 WSS 수신 확인을 구현한다. 실제 Google 인증, 통문 ACL, 후속 수신 토문과의 연동을 입증하지 않는다.

```sh
# 일회용 작업 폴더. 저장소 밖에서 실행한다.
openssl req -x509 -newkey rsa:2048 -nodes -keyout server.key -out server.crt -subj '/CN=localhost' -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' -days 2
bash "$PHONE/tests/fixture.sh" "$BUILD/artifacts/android/cli"
adb -s emulator-5560 reverse tcp:18449 tcp:18449
# aiohttp가 설치된 가상환경에서 실행한다.
python3 "$PHONE/tests/server.py"
```

시험용 debug APK만 설치하고 화면의 localhost 주소를 확인한다. 가상 기기에서 문자 거부·허용, 카메라 촬영, 다운로드와 스크린샷 복사, 통화 녹음 폴더에 가상 WAV 저장, 미디어 재스캔, adb reverse 중지와 앱 재시작 후 복구를 검증한다. 시험 인증서와 키는 저장소에 넣지 않는다.
