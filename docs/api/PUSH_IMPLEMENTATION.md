# #140 PWA 급여 입금 알림 전달 — 구현·활성화·실기기 검증

2026-12-07 확인 기준: 백엔드 [#154](https://github.com/won-payday/backend/pull/154), [#159](https://github.com/won-payday/backend/pull/159), 쿠키 인증 [#160](https://github.com/won-payday/backend/pull/160) 병합 완료(develop `120a9e3`). FE [#82](https://github.com/won-payday/frontend/pull/82) `2632e7c`, [#78](https://github.com/won-payday/frontend/pull/78) `b0ec1e4`는 미병합, 쿠키 인증 [#86](https://github.com/won-payday/frontend/pull/86)은 병합 확인. 이는 조회 시점의 상태이며 최종 배포 SHA가 아니다. 실제 DEV 및 실기기 검증은 NOT_RUN.

최신 [#140](https://github.com/won-payday/backend/issues/140) 범위에 따라 PWA 전달은 별도 선택 기능이다. 촬영 채택 및 외부 전송은 팀 승인 후 결정하고 그 전에는 OFF를 유지한다. 기존 #54/#130/#132 급여 식별·원장 생성·배너 및 [#161](https://github.com/won-payday/backend/issues/161) 전체 사용자 흐름과 구분한다. 기능을 채택하지 않아도 기존 급여 수동 배분 및 신규 급여 진입/복귀 배너가 가능하다. BE 코드가 병합됐다는 사실은 DEV 배포·활성화·실기기 수신 증명이 아니다.

## API-34~37 (구현 계약)

| Method / Path (공통 /api/v1) | Request | data |
|---|---|---|
| GET /push/config (API-34) | 없음 | enabled, vapidPublicKey(null 가능) |
| PUT /push/subscriptions (API-35) | deviceId, endpoint, expirationTime(nullable ms), keys.p256dh/auth | success |
| DELETE /push/subscriptions/{deviceId} (API-36) | path UUID | success |
| POST /notifications/heartbeat (API-37) | deviceId, clientId, sequence, active, acknowledgedNotificationIds | notificationsEnabled, subscribed, notifications[] |

기존 고객 JWT(Bearer 또는 #160의 HttpOnly/Secure/SameSite=Strict 세션 쿠키) + {success,data,error} envelope, Cache-Control: no-store. FE #82는 동일 출처 요청에 credentials: same-origin 및 X-Payday-Browser: 1을 사용하고 토큰이 있을 때만 Authorization을 보낸다. 쿠키 기반 변경 요청은 현행 CSRF 검사에 따라 정상 헤더/출처를 사용한다. 인증 실패는 401, 변경 요청 CSRF/소유권 위반은 403, 신규 등록 한도는 429. 브라우저 인증 통합 및 실제 HTTPS 확인은 별도. 공개 알림 ID는 기기별 UUID, type=SALARY_DEPOSIT. 응답/푸시 payload에 고객명·급여 금액·계좌번호·금융 원장 ID·endpoint/키를 넣지 않는다. FE는 시스템 구독 권한을 별도로 요청하며, 앱 활성 여부는 실제 visibility 및 5초 heartbeat를 통해 전달한다. 기존 API-24 급여 배너는 알림 동의와 독립된 서비스 진입 UI이며 변경하지 않는다.

## 상태·동시성

- 급여 입금/이벤트 처리 코드는 수정하지 않는다. 기존 PayrollEventService가 검증된 신규 급여·동의에 대해서만 기존 payday_notification PENDING을 생성한다. 별도 스케줄러가 **커밋된** 알림만 조회. 급여 입금 트랜잭션에서 외부 네트워크 호출하지 않는다.
- PostgreSQL push_device(본인 기기/암호화 구독), push_client(탭별 sequence/활성), push_delivery(급여·기기 UNIQUE/공개 ID 및 상태). 고객 금융 행 잠금을 추가하지 않고 기기 행 잠금 및 전용 등록 advisory lock으로 직렬화. 동일 clientId의 같거나 작은 sequence는 활성 시각을 갱신하지 않는다. 이미 제시된 같은 기기의 ACK는 역순 요청에서도 단조 확정 가능. 다른 기기/고객 ACK는 무효. 기기 내 하나라도 active=true 및 마지막 수락 시각이 15초 이내면 활성, 명시 active=false는 해당 탭에 즉시 반영.
- 앱 활성: PENDING → OFFERED → ACKNOWLEDGED. ACK 전 동일 탭에 같은 ID 재제시, 기존 탭이 비활성이고 다른 탭이 활성인 경우 재제시 가능. FE의 ID 중복 표시 방지 필요. 활성일 때 Web Push 신규 발송권 취득 금지.
- 앱 비활성: PENDING/OFFERED → CLAIMED(커밋) → SENDING(다시 동의/활성/구독/신규성 확인 후 커밋) → SENT/FAILED/UNKNOWN. claim 시각을 CAS 조건으로 사용하고 다른 WAS에서 SKIP LOCKED. 활성 복귀·구독 교체 시 발송 전에는 다시 대기, 동의 철회·신규성 만료는 SUPPRESSED. 이미 SENDING으로 넘어간 네트워크 요청을 취소하거나 도착한 OS 알림을 회수할 수는 없다. 공급자 응답 유실/프로세스 중단은 UNKNOWN, 60초 경과 미확정 권한도 UNKNOWN. 자동 재전송하지 않으므로 DB 수준 중복 발송권은 방지하되 전송 손실 가능성은 존재한다. SENT는 공급자 HTTP 수락이지 실제 스마트폰 표시 증명 아님.
- 404/410 및 브라우저 만료 시 해당 구독 비밀 정리. 구독 갱신 경쟁에서는 이전 암호문과 일치하는 경우만 정리한다. DELETE는 기기 시스템 푸시 구독만 해제, 급여 알림 동의/앱 알림 유지. FE #82는 명시 로그아웃·계정 변경 시 기존 인증으로 DELETE와 브라우저 unsubscribe를 시도한다. 쿠키 인증에서 로그아웃 및 선택 기능 정리가 경합할 수 있고, 서버 DELETE가 실패하거나 이미 전송 중인 요청의 회수는 보장되지 않으므로 계정 전환·실제 구독 해제를 별도 검증한다. 쿠키 삭제는 이미 복사된 JWT 즉시 전역 폐기를 뜻하지 않는다. 구독 endpoint를 다른 고객에게 자동 인수시키지 않는다.
- 활성화 기준 APP_PUSH_NOT_BEFORE 이상이고 최근 5분 이내, 기기 등록 이후의 PENDING만 전달. OS는 해당 구독 등록 이후 원천만 발송. 기존 PENDING은 소급 발송하지 않는다. 전송 TTL 60초. 5분 창이 닫힌 새 알림은 기기 결과를 요약해 기존 원천의 SENT(앱 ACK 또는 공급자 수락)/FAILED(실패 또는 불명)/SUPPRESSED로 확정. 과거 원천 불변. 현재 구현의 신규성 5분 및 TTL 60초는 운영 활성화 전에 FE·PM과 합의해야 하는 값이다. 다중 기기에서는 원천 알림 1건과 기기별 발송권 1건을 구분한다. F10의 '한 번'이 고객 전체인지 기기별인지 확인하고 합의 전 정책을 바꾸지 않는다.
- 고객별 **신규 등록** 한도는 현재 구독 중이거나 최근 1시간 생성/활동 기기 20개, 기기별 신규 client는 최근 24시간 기록 256개(검토값). 과거 해제·휴면 기기가 평생 등록 한도를 소진하지 않는다. 신규 등록 한도 초과는 HTTP 429 `PUSH_DEVICE_LIMIT_REACHED`, 소유권 충돌은 기존 403 `COMMON_403`. 기존 소유 기기 요청은 신규 등록 한도로 차단하지 않는다. 따라서 20은 동시 활성 기기의 절대 상한이 아니다. FE는 429 응답 시 반복 재등록을 즉시 수행하지 않으며 기존 금융 화면은 유지하고, 재등록은 사용자 조작 또는 합의한 backoff 이후 시도한다. 기존 client sequence 및 기기별 발송 결과 보존; 기록 자동 삭제는 추가 합의 전 수행하지 않는다. 실제 장기 사용량, 기록 보존·삭제/키 회전 정책은 별도 검토한다. 앱 5초 호출의 실제 DEV·다중 WAS 부하/응답 시간 검증 필요.
- 스케줄러는 금융 실행 복구와 별도 1개 스레드/WAS, 2초 fixed delay, 최대 10회 후보 취득 시도/회. 후보 없음은 즉시 종료, 후보 선택 후 재확인 경합은 다음 후보 취득을 시도한다(최대 10회). 네트워크 호출은 짧은 DB 트랜잭션 바깥. 오류는 고정 코드만 로그; 급여 입금/분석 실패로 전파하지 않는다.

## Web Push 보안 및 설정

Java 21 JCA(ECDH, HKDF-SHA256, AES-128-GCM, ES256) 및 JDK HttpClient 사용. 신규 라이브러리 없음. RFC 8291/8188/8292 프로토콜, 공개 RFC 8291 암호화 벡터 테스트. HTTPS 공급자 호스트/경로 allowlist, 포트·사용자정보·query/fragment·인코딩 우회·redirect 금지, 사설 주소 해석 거절. 현재 JDK HttpClient는 Proxy.NO_PROXY(직접 HTTPS)만 지원한다. 자동/환경 프록시를 무조건 따르지 않는다. 인프라 담당자는 두 WAS에서 fcm.googleapis.com, updates.push.services.mozilla.com, web.push.apple.com으로 TCP 443 직접 연결, DNS, TLS 인증서 및 승인 egress 정책을 확인해야 한다. 프록시 필수 환경이면 기능 OFF 유지; SSRF 방어·목적지 제한·TLS·인증 정책 검토 후 별도 승인된 프록시 구현을 검토한다. 임의 프록시나 방화벽 우회 설정은 추가하지 않는다. 실제 provider endpoint 호환성은 별도 검증한다. 임의 URL 전송 금지. Endpoint 및 p256dh/auth는 환경의 별도 AES-256-GCM 키로 암호화(고객/기기 AAD), 고유 확인용 SHA-256 지문만 별도 저장. 키 원문·주소·HTTP 헤더·프롬프트/금융 데이터 로깅 금지.

두 WAS의 환경 설정은 동일한 승인 값으로 런타임 주입. 키는 생성/보관/회전을 승인된 비밀 경로에서 수행하며 Git/FE/채팅/로그에 게시 금지. 형식 오류/키 불일치/누락 시 기능 OFF, 기존 WAS 이용 유지. 명시 ON인데 키/저장 키/연락처 또는 기준시각이 잘못되면 시작 시 고정 WARN `PAYDAY_PUSH_CONFIG_INVALID` 한 줄만 남긴다. 정상 OFF에는 경고 없음. 원문 설정값·예외·키·주소는 출력하지 않는다.

| 변수 | 설명 |
|---|---|
| APP_PUSH_ENABLED | 기본 false, 승인 후 true |
| APP_PUSH_VAPID_PUBLIC_KEY | uncompressed P-256 공개키 65바이트 base64url |
| APP_PUSH_VAPID_PRIVATE_KEY | 동일 키쌍의 P-256 scalar 32바이트 base64url |
| APP_PUSH_VAPID_SUBJECT | 승인된 mailto 연락처 |
| APP_PUSH_STORAGE_KEY | VAPID와 별도 생성한 32바이트 랜덤 AES 저장 키 base64url |
| APP_PUSH_NOT_BEFORE | 새 알림 시작 기준 ISO-8601 offset 시각; 신규 운영 전 기준 확정. 이전 기준 재사용/과거 날짜 입력 금지 |

키 교체 시 기존 구독 재등록과 저장 암호문 처리 계획 필요. 서버 승인된 값 확인 전 기본 OFF. 실제 provider 수락·모바일 OS 전달은 별도 검증해야 한다.

## 스키마 및 배포 주의 (BE + Infra)

#154의 변경 이력: 39/642에서 신규 3개 테이블(초기 0행), 23개 컬럼을 추가해 42/665가 되었다. 이후 #155/#156 회사명 표시 컬럼을 반영한 12/07 develop 확인 기준은 **42개 테이블 / 666개 컬럼**이며 최종 촬영 SHA에서 다시 대조한다. 기존 금융 원천 및 독립 검산은 변경하지 않는다.

DEV ddl-auto=validate에서는 기능이 OFF여도 신규 엔티티 테이블이 없으면 기동 실패할 수 있다. 기존 데이터 보존 시 #70의 승인된 대상 식별·쓰기 중지·전체 백업 및 격리 복원·권한 확인을 선행하고 기존 스키마에 맞춰 #153 → [#154 추가 DDL](../erd/changes/20261207_pwa_push_additive_review.sql) → [회사명 추가](../erd/changes/20261207_payroll_display_name.sql) 순서로 해당 단계만 적용·검증한다. #154 DDL은 정확한 39/642 및 #153 CHECK 기준만 허용하며 42/665는 중간 단계다. 초기 archive 교체가 승인된 경우 최종 이미지와 동일 SHA의 표준 또는 입금 전 전용 archive를 복원·검증한다. 구 39테이블 또는 42/665 archive를 최신 이미지에 그대로 사용하지 않는다. [#70 운영 가이드](../erd/v2.1/dev-apply/README.md) 기준으로 새 WAS 기동 전 DB 호환을 확인한다. 기존 Jenkins/Compose 및 자동 배포 방식은 유지하며 DB 준비·검증과 실제 운영 승인 없이 새 환경을 활성화하지 않는다. 임의 DB 초기화·기존 데이터 삭제 금지. 실제 DEV 적용은 미확인.

## 검증 계획

- 일반 Gradle/기존 금융·AI 회귀 CI, RFC 벡터·주소 검증·저장 암호화 테스트.
- 격리 PostgreSQL 실제 2 연결: 순서 역전·탭 활성·ACK·과거 제외·롤백·발송권 경쟁·OFF·소유권·만료 정리·발송 직전 재검증. 기존 인증 테스트에 JWT/OFF HTTP 계약 추가. 기존 Seed 검증 재실행.
- 두 WAS 동일 설정, 실제 HTTPS FE #82 및 Android Chrome 설치/구독. 알림 ON/OFF, 앱 사용·홈 이동·종료·잠금, ACK 전 종료, 복수 탭/기기, 로그아웃·계정 전환(서버 DELETE 실패/late 요청 포함), 재구독, VAPID 미설정, 404/410 및 통신 실패. 기존 PENDING 소급 발송 없음. P01 수동·P02 신규 입금, 기존 금융 분석/승인/실행 회귀. 기기 OS 전달, 금융 계산, 성능과 배포는 실제 증거로만 성공 표시.
- 초기 데이터 및 기존 독립 금융 기대값 유지. 실제 외부 푸시 호출은 승인된 실기기 합성 시연만. 팀 승인 및 FE 통합 전 기능 OFF 유지.

참고 표준: [RFC 8291](https://www.rfc-editor.org/rfc/rfc8291), [RFC 8188](https://www.rfc-editor.org/rfc/rfc8188), [RFC 8292](https://www.rfc-editor.org/rfc/rfc8292).

## FE 일괄 공유 목록 (미전달)

- #140/#154 ↔ FE #82: API-34~37 구현 계약, 429 PUSH_DEVICE_LIMIT_REACHED 처리, 기존 403 소유권 오류, 신규 알림 5분/TTL 60초 합의, 동일 ID 중복 표시 방지/ACK, 구독 해제 및 로그아웃·계정 전환 오류 처리.
- DEV HTTPS 및 실제 기기 통합 이전에는 연동 완료로 표시하지 않는다. 12/08 촬영에 PWA 푸시를 포함할지는 최신 #140/#161에서 팀 결정 후 기록한다. 최종 기능 보고 시 일괄 전달한다.

## 최초 푸시 활성화 설정 자동 생성 (#140)

운영 담당자가 활성화를 승인한 뒤 **최초 1회만** Linux/POSIX 호스트에서 실행한다. Python 3 및 OpenSSL 명령이 필요하며 Gradle 의존성·DB 테이블·별도 서비스는 추가하지 않는다. 실제 운영 연락처는 승인된 주소를 사용한다.

```bash
install -d -m 700 "$HOME/.config/wlp-push"
python3 scripts/init_push_config.py \
  --output "$HOME/.config/wlp-push/.env.push" \
  --subject 'mailto:ops@example.invalid' \
  --activate
```

예시 연락처는 설명용이므로 실제 운영자 연락처로 바꾼다. 스크립트는 P-256 VAPID 공개·개인키, 별도의 32바이트 저장 암호화 키, 파일 생성 시각(UTC ISO 8601)을 포함한 환경설정 5개를 **Git 외부 0700 디렉터리의 0600 파일**에만 생성한다. 출력에는 키/설정값이 없다. 기존 파일은 내용을 조회하지 않고 재사용하며 덮어쓰기·키 회전·기준시각 재설정을 수행하지 않는다. `APP_PUSH_NOT_BEFORE`는 실제 WAS 활성화 시각이 아니라 파일 생성 시각이다. 반드시 최초 연결 및 활성화 직전에 생성하는 것을 권장한다. 파일을 미리 생성했거나 재활성화하는 경우 키 파일을 덮어쓰지 말고 승인된 실제 활성화 시작시각(ISO 8601 offset 포함)을 두 WAS의 런타임 environment에서 동일하게 별도 override한다. 최근 5분 창만으로 과거 알림 제외를 보장하지 않는다. 키 회전은 구독·기존 암호문에 영향을 주므로 별도 승인 절차를 따른다.

루비님은 기존 승인된 WAS 런타임 비밀 주입 경로에 이 파일을 연결한다. 현재 Compose에서 env_file을 채택하는 경우 두 WAS의 해당 서비스에 **동일한 비밀 파일 내용**을 연결할 수 있다(운영 환경에 실제 경로/서비스명 확인 필요).

```yaml
services:
  was:
    env_file:
      - /approved/private/path/.env.push
    environment:
      APP_PUSH_ENABLED: "false"
```

ON/OFF는 키 파일과 분리한다. 새 파일에는 `APP_PUSH_ENABLED`를 넣지 않는다. 위처럼 Compose environment의 기본값을 명시적으로 `"false"`로 두고 승인된 활성화 시 `"true"`, 중지 시 `"false"`로 바꾼 뒤 두 WAS를 기존 배포 경로에서 재생성하고 실제 `GET /api/v1/push/config`의 enabled 값을 확인한다. 비밀 파일은 변경·삭제하지 않는다. 초기 초안으로 이미 생성한 파일에 `APP_PUSH_ENABLED=true`가 있더라도 스크립트는 덮어쓰지 않으며, 위 environment의 명시적 false가 우선해야 한다. Compose environment가 env_file보다 우선하므로 키·기준시각의 의도하지 않은 중복·빈값 override를 확인한다. 호스트의 일반 .env에 파일을 두는 것만으로 컨테이너 내부에 전달된다고 가정하지 않는다. 실제 런타임 파일·Compose·Jenkins 변경/배포는 이 스크립트가 수행하지 않는다. env_file 경로/파일은 Git·이미지·빌드 로그에 포함하지 않고, 기존 비밀 접근/백업 정책을 적용한다. 두 WAS에서 동일한 키를 사용하며 컨테이너 재생성 시 기존 설정을 유지한다. 키 원문을 보여주는 docker inspect / docker compose config / cat 명령 결과를 공유하지 않는다.

### 키 백업·분실 대응 (운영 승인 전 확인, #70)

- 최초 활성화 전에 Infra/BE가 기존 승인된 비밀관리 경로에서 암호화된 백업 위치와 복원 담당자, 최소 접근 권한, 보존 기간 및 별도 격리 복원 검증을 합의한다. 두 WAS가 서로 다른 키를 생성하지 않는다. 백업에는 동일한 VAPID 키쌍·저장 키·연락처·기준시각을 보존하고 DB 백업과 키 버전의 대응관계를 기록한다. 키 원문/실제 비밀 경로/접근 자격증명은 GitHub·채팅·로그에 남기지 않는다. #70에는 담당자, 승인·검증 여부, 안전한 운영 기록 참조 및 키 버전 식별자 등 비밀이 아닌 정보만 기록한다.
- VAPID 개인키 분실 시 먼저 OFF하고 승인된 동일 키쌍 백업을 복원한다. 복원이 불가능하면 새 키쌍 발급 및 기존 브라우저 구독 재등록이 필요하다. 저장 암호화 키 분실 시 기존 암호문 복호화가 불가능하므로 동일 키 백업을 먼저 복원하며, 불가 시 별도 승인된 구독 정리·재등록 계획을 수립한다. 공유 DB 초기화/기존 이력 삭제/자동 키 회전은 수행하지 않는다.
- OFF 전환은 두 WAS에서 확인한다. 이미 외부 푸시 서비스가 수락한 요청은 회수할 수 없다. 재활성화 시 동일 키·새 승인 기준시각을 두 WAS에 일치시키고 신규 알림, 과거 미발송, 재구독 및 기존 금융 기능을 검증한다. 실제 백업 위치·권한·복원 증거는 Infra 협의 및 검증 전 미확정이다.

최신 DB 스키마·HTTPS/egress·FE 준비 및 기존 승인 게이트 확인 후 기존 배포 경로로 WAS를 재생성한다. 인증된 HTTPS 브라우저 또는 기존 Bearer로 GET /api/v1/push/config에서 enabled=true 및 공개키 응답만 확인하고 실제 PWA 수신을 검증한다. 기본 OFF 및 모든 설정 검증 규칙은 그대로이며 미설정 상태에서 기존 금융 기능과 DB 정책을 바꾸지 않는다. 이 변경은 앱 내부 알림과 시스템 푸시의 활성화 정책을 분리하지 않는다.


## #140 실제 활성화·수신 인수 체크리스트 (12/07 정리)

### A. 사전 승인 및 OFF 기준선 (BE/Infra/PM, FE 준비와 병행)

- [ ] PM/FE: 촬영 채택 여부, 기기별/고객별 1회 기준, 5분 신규성/60초 TTL, 기기 등록 한도·실패 안내 범위 승인. 미채택 시 N/A 사유와 OFF 확인을 #140/#161에 기록하고 외부 발송하지 않는다.
- [ ] BE/Infra: #70 최종 BE/FE/Infra SHA 및 이미지 digest, 최신 스키마, 입금 전 fixture와 보존/복구 승인 확인. 운영자 모의 입금 권한은 [infra#27](https://github.com/won-payday/infra/issues/27)과 분리하여 확인. 06:00 KST 이후 승인된 시연 자료·시각 사용. 실제 신규 급여 원천과 알림 created_at이 현재 시각 기준으로 유효해야 한다.
- [ ] Infra: 두 WAS의 동일 키 및 기준시각, 백업/격리 복원 증거, 승인된 직접 HTTPS egress와 시각 동기화 확인. 실제 비밀값을 출력·공유하지 않는다. OFF에서 GET config 200/enabled=false/공개키 없음, 실제 FE heartbeat 미시작, 기본 금융 흐름 유지 확인.
- [ ] FE: #82/#78과 이미 병합된 #86의 최종 통합 빌드 및 HTTPS Android Chrome 설치/Service Worker/동일 출처 쿠키 인증 확인. #162의 보안 회귀는 별도 진행 중이며 기존 CI 및 정적 대조는 실기기 PASS가 아니다.

### B. 채택·승인된 경우만 ON 후 검증 (실제 DEV/Android)

| 케이스 | 확인 방법 및 합격 기준 |
|---|---|
| API-34~37/인증 | 실제 HTTPS 동일 출처 쿠키의 config 200, 정상 등록/갱신·해제 및 heartbeat 200, 인증 없는 요청 401, 누락·외부 출처의 쿠키 변경 요청 403, 타 고객 기기 접근 403, 신규 등록 한도 429 및 반복 등록 중단. Bearer 호환과 OFF 계약도 확인. 한도/타 고객 검증은 승인된 격리 환경에서 수행 가능. |
| 앱 활성 | 합성 고객 최초 설정·급여 알림 동의 ON, 기기 준비 후 승인된 신규 급여 입금. 5초 heartbeat에서 같은 기기 ID 제시, 대시보드 표시 후 ACK, 배너 조회 갱신. 동일 이벤트 재호출·복수 탭·재조회에서 원장 및 동일 기기 발송권/표시 중복 없음. 다른 화면에서는 토스트 자동 이동 없음. |
| OS 수신 | 별도 신규 급여 사건으로 알림 권한/구독 ON, 앱을 백그라운드로 이동 또는 종료·잠금하고 활성 탭이 없음을 확인한 뒤 입금. 공급자 HTTP 수락과 Android 실제 알림 표시를 별개 기록. 잠금 해제 및 알림 클릭 시 현재 본인 세션의 급여 진입·원금 재조회. |
| 동의·권한 | 급여 알림 미동의, OS 권한 거절, 구독 해제, 이전 구독 만료/404·410, 로그아웃·계정 전환·새로고침 및 재구독을 구분. 미동의/만료/과거 사건은 새 발송 없음. 이전 고객 알림 데이터가 다음 고객 화면에 노출되지 않으며 이미 전송 중인 알림 회수 불가도 별도 기록. |
| 오류·중복 | 구독 실패·네트워크 단절·ACK 전 앱 종료·활성 복귀·두 WAS 경합에서 기존 금융 흐름 유지, 발송권 중복 없음. UNKNOWN/FAILED를 실기기 수신 PASS로 표시하지 않음. 5분 경과/60초 TTL 경계 및 실제 5초 heartbeat 부하·응답 지연 확인. |
| 중단/복귀 | 승인된 기존 배포 경로로 두 WAS OFF 및 config 확인, FE 재진입 시 heartbeat 중지, 신규 발송 없음·일반 배너/수동 배분 유지. 해제 요청은 OFF에서도 처리 가능. 키·DB 이력을 임의 삭제하지 않음. 재활성화 시 동일 키/새 승인 기준시각 확인. |

서로 다른 알림 케이스에 하나의 이미 소비된 급여 사건을 재사용하지 않는다. 승인된 독립 fixture/격리 복원 또는 서로 다른 검증된 신규 사건을 사용한다. 실제 공유 DB의 원장이나 알림 상태를 임의 수정/삭제·되감기하지 않는다.

### C. 증거 기록

각 케이스마다 PASS / FAIL / NOT_RUN / N/A(팀 합의 범위 제외), 검증 환경·일시, 최종 BE/FE SHA 및 DB 원천 버전, 합성 사건 식별자(민감정보 제외), 기대/관찰 결과, 마스킹한 상태 및 필요 시 실기기 화면·승인된 내부 운영 기록 참조를 남긴다. API 응답 성공/DB SENT는 실제 OS 표시 증거가 아니다. 결과를 #140에서 추적하고 최종 시연 인수 #161에 연결한다. 필수 증거 또는 미채택 팀 합의가 없으면 #140을 닫지 않는다.
