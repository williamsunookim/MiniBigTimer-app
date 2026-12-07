# 미니빅 타이머 (MiniBig Timer Android)

미니빅(MiniBig) 스마트 스위치(PushMini / SwitchMini)와 동일한 로컬 BLE GATT 프로토콜(`2b8d0001-...`)을 사용하여, **정해진 시간에 자동으로 불을 켜거나 끄는 안드로이드 네이티브 앱**입니다.

## 주요 기능
- **실제 MiniBig BLE 프로토콜 지원**: 스캔 시 광고 패킷(Manufacturer Data)에서 IDV(2바이트) 및 Modern/Legacy 버전을 자동 추출합니다.
- **백그라운드 정시 예약 실행**: Android `AlarmManager(setExactAndAllowWhileIdle)` + `ForegroundService(connectedDevice)`를 사용하여 화면이 꺼져 있어도 정해진 시각에 자동으로 블루투스를 연결해 ON/OFF 명령을 전송한 뒤 연결을 해제합니다.
- **요일별 반복 / 1회 예약 & 재부팅 복구**: 휴대폰을 재부팅해도 예약이 유지됩니다.
- **즉시 제어 & 로그 확인**: 앱에서 바로 불 켜기/끄기를 테스트하고 응답(`0xFD`) 로그를 확인할 수 있습니다.

---

## APK 파일 만드는 방법 (2가지)

### 방법 1: PC / Android Studio 없이 GitHub에서 무료로 APK 바로 받기 (추천)
이 프로젝트 안에 자동 빌드 설정(`.github/workflows/build-apk.yml`)이 이미 들어 있습니다.
1. GitHub(https://github.com)에 무료 계정으로 로그인 후 새 저장소(Repository)를 만듭니다 (Private 가능).
2. 이 ZIP 파일의 압축을 풀고, 안의 파일 전체를 GitHub 저장소에 업로드합니다.
3. 저장소 상단의 **Actions** 탭을 클릭하면 `Build MiniBig Timer APK`가 자동으로 실행됩니다 (약 1~2분 소요).
4. 완료된 실행 항목을 클릭 → 맨 아래 **Artifacts**에서 `MiniBigTimer-debug-apk`를 다운로드하고 압축을 풀면 `app-debug.apk` 파일이 나옵니다.
5. 해당 APK를 안드로이드 폰으로 옮겨 설치합니다.

### 방법 2: PC(Android Studio)에서 직접 빌드하기
1. Android Studio에서 압축을 푼 폴더를 엽니다 (`Open`).
2. Gradle 동기화가 끝나면 상단 메뉴 **Build → Build Bundle(s) / APK(s) → Build APK(s)**를 클릭합니다.
3. `app/build/outputs/apk/debug/app-debug.apk` 파일이 생성됩니다.

---

## 설치 후 스마트폰 권장 설정
1. 앱 실행 후 **블루투스(근처 기기)** 및 **알림** 권한을 허용합니다.
2. 상단 **[절전 해제]** 버튼을 눌러 배터리 최적화에서 제외해 두면, 밤사이 취침 모드(Doze)에서도 예약이 밀리지 않고 정확하게 실행됩니다.
3. **[기기 스캔]**으로 미니빅을 등록한 뒤 **[불 켜기 / 불 끄기]** 버튼으로 정상 작동을 먼저 확인하세요.
   - 만약 반응이 없다면 **[프로토콜 설정]**에서 `Legacy (0x02)` 스위치를 켜거나 `DP 번호`를 변경해 테스트할 수 있습니다.
4. 공식 미니빅 앱이 블루투스 연결을 계속 점유하고 있으면 연결이 실패할 수 있으므로, 공식 앱은 종료해 두는 것을 권장합니다.
