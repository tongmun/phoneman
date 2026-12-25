# 통문 · PhoneMan Android v0.0.1

[![PhoneMan v0.0.1](https://img.shields.io/badge/PhoneMan-v0.0.1-222222)](https://github.com/tongmun/phoneman/releases/tag/v0.0.1)

용골 v1.2.1의 통문 OpenAPI·AsyncAPI 계약, Kotlin 생성기, Android Keystore와 사용자 진입점을 사용한다. Android 앱 이름은 **통문**, 패키지는 `com.tongmun.phoneman`이다. 사진·녹음은 파일을 올리고 참조를 지정 수신자에게 전달한다. SMS는 발신번호와 본문이 메시지에 직접 들어간다. 앱이 직접 통화를 녹음하거나 업무를 분류하지 않는다.

**v0.0.1은 소스 릴리즈다.** 개발용 APK는 배포하지 않는다. 운영 주소는 [모바일 설정](yongol/mobile.yaml)의 `https://jw.tongmun.com`이다. 실기기에서 승인 페이지가 자동으로 열리는 단계까지 확인했다. 화면의 ‘완료’는 통문이 메시지 접수를 확인했다는 뜻이다. 수신 토문의 업무 완료나 장기 보관을 보장하지 않는다.

## 화면

통문 웹과 같은 공식 소나무 PNG를 앱과 런처에서 사용한다. 연결 전에는 서버 주소와 연결 버튼, 승인 페이지는 자동으로 열린다. 대기 화면에서 확인 코드와 다시 열기를 펼칠 수 있다. 연결한 뒤에는 각 수집 항목의 범위와 수신자, 전송 대기·완료 건수를 구분해 표시한다.

## 빌드

저장소 루트에서 [generate.sh](generate.sh)를 실행한다. 기본값은 인접한 `../tongmun`의 `yongol/` 명세와 PATH의 `yongl`이다. 다른 경로를 쓸 때는 `TONGMUN`과 `YONGL`을 지정한다. 새 출력 경로를 지정한다. 통문 서버 코드를 폰에 넣지 않는다. Gradle 빌드 대상은 생성한 Android 앱이다.

```sh
bash generate.sh /tmp/phoneman-new
cd /tmp/phoneman-new/artifacts/android/cli
gradle assembleDebug
```

JDK 17, Android SDK 36, Gradle 8.13을 쓴다. Android 13 이상에서 수집한다. 용골 생성기가 사용자 매니페스트 병합을 제공하지 않아 생성 후 debug·release 공통 오버레이를 복사한다. 배포 서명은 별도다.

## 권한과 대상

1. [AndroidManifest.xml](AndroidManifest.xml)의 `application` 아래에 허가된 수신자를 먼저 지정한 뒤 빌드한다. 아래 표의 각 이름을 `android:name`으로, 수신 토문 이름을 `android:value`로 적는다. 앱에는 수신자를 편집하는 화면이 없다.
2. 앱에서 **통문 연결**을 누른다. 기기에서 생성한 키의 SHA-256과 발행 주제를 보내고 승인을 요청한다. 자동으로 열린 통문 브라우저 화면에서 Google 로그인과 2단계 인증을 진행한다. 기기명과 확인 코드를 대조하고 직접 승인한 뒤 창을 닫거나 뒤로가기로 앱에 돌아온다. 앱의 **코드 확인 · 브라우저 다시 열기**에서 기존 요청을 다시 열 수 있다. 조회 중 일시적으로 연결이 끊기면 만료 전까지 같은 요청으로 재조회한다.
3. 통문 운영자가 승인된 기기 키를 책상토문으로 등록하면 **기기 등록 재확인**을 누른다. 앱은 `GET /v1/whoami`의 `name=phoneman`과 `actor_kind=tomun`을 모두 확인한다. 미등록·프론티어·분류 누락일 때 승인 키를 보관하고 연결을 보류한다. 요청 본문으로 역할을 자칭하지 않는다.
4. 필요한 항목만 켜고 각각 시스템 권한을 승인한다. 수집 스위치를 끄면 해당 항목의 기존 대기 자료 전송도 멈춘다. 권한을 다시 허용하면 이전에 대기하던 자료는 전송될 수 있다.

| 항목 | 필요한 권한 | 수집하지 않는 항목 |
|---|---|---|
| 촬영 사진 | `READ_MEDIA_IMAGES` 전체 접근 | 일부 사진만 선택한 권한으로는 감시하지 않는다. 앱이 카메라를 직접 열지 않는다. |
| 통화 녹음 파일 | `READ_MEDIA_AUDIO` | 마이크, 통화 내역, 통화 종료 이벤트와 전화번호를 읽지 않는다. |
| 수신 문자 | `RECEIVE_SMS` | 과거 문자함, 연락처를 읽지 않는다. |

네트워크와 부팅 복구에는 `INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`를 쓴다. SMS 권한을 승인하면 일반 문자 전체가 대상이다. 발신번호별 선택이나 인증번호 필터링 기능은 없다.

 실제 통문 서버에서 phoneman 키에 아래 발행 권한을 부여하고 수신자별 구독과 ACL을 확인해야 한다. 기기마다 키가 다르다. 업로드와 발행 모두 HTTPS 또는 WSS의 Bearer 인증을 쓴다. 입력은 설치 직후 전부 꺼져 있다. 항목별로 켜고 Android 권한을 허용한 뒤 발생한 자료만 수집한다.

| 주제 | 매니페스트 application의 meta-data 이름 | 자료 |
|---|---|---|
| phoneman.photo.created | phoneman.imageRecipient | file_id, MIME, 바이트 수 |
| phoneman.recording.created | phoneman.talkRecipient | file_id, MIME, 바이트 수 |
| phoneman.sms.received | phoneman.talkRecipient | 발신번호, 문자 본문 |

운영 매니페스트에는 수신자가 없다. 허가된 토문 이름을 배포 전에 android:value에 명시한다. 미지정·연결 해제·권한 회수 시 발행을 멈춘다. 대기 중 수신자나 인증키가 바뀌어도 기존 자료를 다른 대상으로 넘기지 않는다. 이 경우 보류 자료의 수동 복구가 필요하다. 문자는 비밀번호·인증번호를 포함할 수 있으므로 대상 신뢰와 수집 동의를 확인한다. 앱 내 연결 해제와 서버 키 폐기는 별개다.

## 처리 범위

* MediaStore 기본 내부 공유 볼륨의 생성 세대를 기록한다. [Collect.kt](yongol/cli/custom/android/Collect.kt)의 카메라 소유 패키지 허용 목록과 `DCIM/Camera/` 또는 `Pictures/` 바로 아래인지 함께 확인한다. 소유 앱을 확인할 수 없는 사진은 제외한다. Download와 Screenshots, 카메라 경로로 직접 복사한 파일은 제외한다. 일부 제조사 카메라는 별도 검증이 필요하다.
* 통화 녹음은 Recordings/Call, Recordings/Call Recordings, Recordings/Calls, Call 바로 아래의 공개 오디오만 감지한다. IS_PENDING 해제 후 3초 간격 크기·해시 재확인으로 쓰는 중인 파일을 미룬다. 긴 쓰기 중단과 제조사 전용 비공개 저장소는 보장하지 않는다.
* SMS_RECEIVED로 일반 수신 문자를 수집한다. 과거 문자·MMS·RCS·OS가 보호하는 인증 문자는 대상에서 빠질 수 있다. Google Play SMS 정책 및 제조사 권한은 실기기 검증이 필요하다.
* JobScheduler가 미디어 변경을 감지하고 15분 주기의 보조 작업을 예약한다. 부팅과 업데이트 후 감시를 재등록한다. OS 절전·백그라운드 제한에 따라 지연될 수 있다. 강제 종료 중에는 수신되지 않으며 사용자가 앱을 다시 열어야 한다.
* SQLite 대기 자료는 Keystore AES-GCM으로 암호화하고 파일 사본은 앱 내부 noBackupFilesDir에 보관한다. 파일 자체에 앱 수준 추가 암호화는 없다. 접수 확인 후 사본과 큐 본문을 비우고 중복 방지 ID를 남긴다. 무관한 재복사 파일까지 해시로 합치지 않는다. 크기가 0이거나 1GiB를 넘으면 대기열에 넣지 않고 크기 확인 필요 표시를 남긴다. 실제 상한과 보존은 통문 권한 및 설정에 따른다.
* [Transport.kt](yongol/cli/custom/android/Transport.kt)가 `POST /v1/files`로 요청하고 `PUT /v1/files/content`에 최대 1MiB씩 올린다. 중단 시 서버가 알려준 offset부터 재개한다. `POST /v1/files/complete`를 마치면 `/ws`로 같은 ID의 지정 `report`를 보낸다. 오류 시 JobScheduler의 지수 지연을 사용한다. 서버가 영구 거절한 작업도 대기 중이므로 설정을 점검한다.

## 2026-12-25 검증 결과

Windows Android 에뮬레이터 PhoneMan36(Android 16, API 36)에서 여러 시험 빌드를 거친 누계다. 용골 검사·생성에서 check와 lint가 모두 0건이었고 기본 설정과 시험 설정 각각 `assembleDebug`에 성공했다. 기기에는 로컬 시험용 APK만 설치했다.

| 검사 | 관찰 결과 |
|---|---|
| 가상 후면 카메라로 촬영 | 사진 4건 접수. 다운로드·스크린샷 폴더와 카메라 폴더에 직접 복사한 이미지 3건 제외 |
| 공개 통화 녹음 폴더에 합성 WAV 추가 | 3건 접수. 쓰는 도중 크기가 바뀐 파일은 최종 1,152,044바이트로 접수 |
| SMS 주입 | 권한 거부 중 0건, 승인 후 3건 접수 |
| 업로드 중 첫 1MiB의 응답을 503으로 처리 | 1,048,576바이트부터 재개하고 SHA-256 일치 |
| 앱이 배경에 있을 때 수집, 연결 차단, 강제 종료 후 직접 재실행, 연결 복구 | 대기 문자 재전송 확인. 최종 10건 접수, 대기 0건, 같은 ID 중복 접수 0건, 앱 충돌 기록 0건 |

**미검증** · 실제 Google 로그인과 2단계 인증, 수신자 권한 검사와 후속 보관, 실제 휴대폰 제조사의 카메라·통화녹음 경로, 부팅 후 자동 복구, 장시간 절전, 배포 서명과 스토어 심사는 별도 검증이 필요하다.

## 격리 시험

새 출력 사본만 사용한다. 시험 서버는 가상 승인, 해시 기반 키 확인, 업로드 offset·SHA-256 검증, 1MiB 지점 503 주입과 WSS 수신 확인을 구현한다. 실제 Google 인증, 통문 ACL, 후속 수신 토문과의 연동을 입증하지 않는다.

PhoneMan은 발행 전용이다. 로그인 요청의 `subscribe`는 빈 배열이고 `register`를 보내지 않으므로, 선택 항목인 `register.subscription_rules`를 쓰지 않는다. 시험 서버는 로그인 요청의 빈 `subscribe`와 `subscription_rules` 생략, 발행의 `subscription_rules`·`reply_to` 미포함, 지정 수신자와 기존 주제 3종을 확인한다.

```sh
# 저장소 루트에서 시작한다. 시험 전용 가상 기기와 임시 폴더를 사용한다.
PHONE="$PWD"
WORK="$(mktemp -d)"
BUILD="$WORK/build"
bash generate.sh "$BUILD"
cd "$WORK"
openssl req -x509 -newkey rsa:2048 -nodes -keyout server.key -out server.crt -subj '/CN=localhost' -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' -days 2
bash "$PHONE/tests/fixture.sh" "$BUILD/artifacts/android/cli"
(cd "$BUILD/artifacts/android/cli" && gradle assembleDebug)
adb -s emulator-5560 reverse tcp:18449 tcp:18449
adb -s emulator-5560 install -r "$BUILD/artifacts/android/cli/app/build/outputs/apk/debug/app-debug.apk"
# aiohttp가 설치된 가상환경에서 실행한다.
python3 "$PHONE/tests/server.py"
```

위 명령은 빌드 경로를 읽을 수 있는 환경의 adb를 전제로 한다. Windows adb.exe를 쓰면 APK 경로를 Windows 형식으로 변환한다. [시험 설정](tests/fixture.sh)은 생성한 사본의 주소를 바꾸고 시험 인증서만 신뢰하도록 설정한다. 기기 화면에서 `https://localhost:18449`를 확인한 후에만 연결한다. [시험 서버](tests/server.py)는 임시 승인과 접수만 모사하며 메모리에 자료를 보관한다. 가상 기기에서 문자 거부·허용, 카메라 촬영, 다운로드와 스크린샷 복사, 통화 녹음 폴더에 가상 WAV 저장, 미디어 재스캔, adb reverse 중지와 앱 재시작 후 복구를 검증한다. 종료할 때는 서버를 중단하고 `adb -s emulator-5560 reverse --remove tcp:18449`로 포트 연결을 해제한다. 시험 인증서와 키는 저장소에 넣지 않는다.

전송 작업마다 첫 자료를 보내기 전에 같은 신원을 다시 확인한다. 시험 서버의 작업 폴더에서 `identity.txt`에 `frontier` 또는 `missing`을 적으면 각각 프론티어 및 필드 누락을 모사한다. `tomun`으로 바꾸면 같은 승인 키로 재확인할 수 있다. 파일이 없을 때의 기본값 `tomun`은 시험 대역에서만 사용한다.
