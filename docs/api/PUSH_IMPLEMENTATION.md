# #140 PWA 급여 입금 알림 전달 — 검토 후보

## 12/09 · #205 운영 콘솔 및 웹 내부 알림 계약 (검토 후보)

- API-34 GET /push/config: 기존 enabled와 vapidPublicKey는 **OS Web Push** 상태 그대로. 새 boolean inAppEnabled가 true이면 키가 없어도 heartbeat를 시작한다. 앱 heartbeat 준비/기기 식별은 OS PushManager·Notification 권한·서비스 워커 등록과 분리(PC 동일 출처 휴대폰 프레임 포함, 일반/심사위원 REAL에서만). 실제 학생 /demo는 기존 실제 금융 API 차단 유지, 익명 방송은 BE #206 별도 계약.
- API-37 기존 5초 heartbeat/sequence/ACK 및 15초 active 기준 재사용. 알림 동의 OFF 고객도 접속 신호는 저장하며 notificationsEnabled=false/빈 알림. 기기 권한은 OS Push에만 필요. 급여 입금 및 신규 급여 배너는 수신 동의와 독립. 알림을 표시한 뒤에만 ACK. 공급자 수락은 실제 OS 표시 성공과 구분.
- 팀 운영자 전용 API는 공개 고객 Swagger와 분리. [ADMIN_CONSOLE_IMPLEMENTATION.md](ADMIN_CONSOLE_IMPLEMENTATION.md), [admin-openapi.yaml](admin-openapi.yaml). 별도 승인 HTTPS/운영자 자격, 프론트 메모리에서만 수동 입력·관리, 고객 JWT/쿠키·학생/QR 경로와 혼용 금지. 관리 API의 실제 UI 연동 및 Gateway 검증 전 공개 운영 경로 금지.
- GET /api/v1/internal/admin/users?size=30&cursor=user_N: registeredUsers/onlineUsers는 전체 DB 고객의 집계(관측 OFF이면 onlineUsers=null), users/nextCursor는 승인 owner/login이 일치하고 활성인 합성 계정의 상세만 제공. 비승인 고객은 개인별 ID/가명·접속/동의/기기 등록/설정/금액을 반환하지 않는다. CHECK_REQUIRED는 지급 가능 확정이 아니며 POST /payroll/preview에서 서버 전체 검산. PAID_RECORDED는 급여 원장/이벤트 기록이 확인된 상태. 폴링으로 notificationStatus 갱신. 조회 실패/미확인은 0 또는 미접속으로 단정하지 않음.
- POST /api/v1/internal/admin/payroll/preview: scope=ALL, userIds=[] 또는 SELECTED, userIds=[user_N,...]. 반환 candidates·eligibleCount·ticket(없으면 null). ALL은 전체 승인 대상이며 페이지 범위 아님. 확인창은 READY 대상/금액 및 제외 사유를 그대로 표시, 실제 confirm에는 ticket만 전송. POST /payroll/confirm 결과는 고객별 PAID/ALREADY_PAID/BLOCKED/UNKNOWN 및 notificationStatus; 응답 유실 시 상태 조회/미리보기 후 운영자 재확인, 같은 승인 ticket 유효기간에만 안전 재시도. 금액·날짜·계좌를 프론트에서 보내거나 계산하지 않는다.
- 운영자 UI는 승인된 합성 고객만 실제 지급 가능. 기존 고정 P02(12/07~10) 및 P03(12/07) 승인 원천 유지. #208의 [PRE_CREDIT 준비 모드](../seed/v2.1/demo-date/DEMO_ACCOUNT_BATCH.md) 및 D194 owner별 SG 원천 연결 구현 후보가 존재한다. 실제 검토 자료 digest 승인·운영용 자료 생성/계정 배정/지급 실행은 미수행이며 날짜별 CI 검증은 별도 확인한다. 기존 표준 rolling/상시 가입 pack과 미준비·미승인 계정은 지급 제외 또는 검산 차단. 학생 Mock 전원 방송/초기화는 #206/#67 이후.

아래 과거 설명의 단일 OFF 조건보다 위 최신 #205 분리 계약을 우선한다. APP_PUSH_IN_APP_ENABLED 기본 false(운영 승인 후 별도 true), 선택 APP_PUSH_IN_APP_NOT_BEFORE(ISO OffsetDateTime). 미지정은 기존 유효 APP_PUSH_NOT_BEFORE 또는 명시 기준 없는 신규성 검사(기기 생성 이후·최근 5분·현재 동의) 사용. 고정 기준 없는 앱 전용 모드에서 기기별 처리 증빙 없는 과거 PENDING은 자동 요약 변경하지 않는다. 유효 기준 또는 기기별 처리 증빙이 있는 건의 sweep은 앱만 ON이어도 수행. APP_PUSH_ENABLED 및 키·기준시각은 OS 발송에만 필요. 잘못된 앱 전용 기준 입력은 앱 알림만 OFF. 실환경 FE·PWA·부하 검증 별도.

기본 OFF에서 앱 heartbeat/접속 관측은 중지되며 OS도 OFF이면 PushScheduler 작업을 등록하지 않는다. 발표용 앱 알림을 쓰려면 두 WAS에서 APP_PUSH_IN_APP_ENABLED=true를 명시 승인한다. 기존 OS Web Push를 ON으로 사용하는 환경에서도 기존 앱 활성/ACK 동작을 보존하려면 앱 스위치를 별도로 true로 설정·검증해야 한다. 고객 수신 동의는 이 서버 운영 스위치와 별개이고 기존 급여 입금·배너는 변경하지 않는다.

기준: [frontend#82](https://github.com/won-payday/frontend/pull/82), 해당 head e6d10f9의 src/api/push.ts와 PushNotifications.tsx, pushDevice.ts, sw.js. 기존 #54/#130/#132 급여 식별·원장 생성·배너 계약과 분리. 12/08 촬영 이후 별도 검증 대상. 실제 통합 검증과 팀 스키마/외부 통신 승인 전 Draft 유지.

## API (제안 번호)

| Method / Path (공통 /api/v1) | Request | data |
|---|---|---|
| GET /push/config | 없음 | enabled, vapidPublicKey(null 가능), inAppEnabled |
| PUT /push/subscriptions | deviceId, endpoint, expirationTime(nullable ms), keys.p256dh/auth | success |
| DELETE /push/subscriptions/{deviceId} | path UUID | success |
| POST /notifications/heartbeat | deviceId, clientId, sequence, active, acknowledgedNotificationIds | notificationsEnabled, subscribed, notifications[] |

기존 고객 JWT + {success,data,error} envelope, Cache-Control: no-store. 공개 알림 ID는 기기별 UUID, type=SALARY_DEPOSIT. 응답/푸시 payload에 고객명·급여 금액·계좌번호·금융 원장 ID·endpoint/키를 넣지 않는다. FE는 시스템 구독 권한을 별도로 요청하며, 앱 활성 여부는 실제 visibility 및 5초 heartbeat를 통해 전달한다. 기존 API-24 급여 배너는 알림 동의와 독립된 서비스 진입 UI이며 변경하지 않는다.

## 상태·동시성

- 급여 입금/이벤트 처리 코드는 수정하지 않는다. 기존 PayrollEventService가 검증된 신규 급여·동의에 대해서만 기존 payday_notification PENDING을 생성한다. 별도 스케줄러가 **커밋된** 알림만 조회. 급여 입금 트랜잭션에서 외부 네트워크 호출하지 않는다.
- PostgreSQL push_device(본인 기기/암호화 구독), push_client(탭별 sequence/활성), push_delivery(급여·기기 UNIQUE/공개 ID 및 상태). 구 약관 계약 OFF는 고객 금융 행 잠금을 추가하지 않고 기기 행 잠금 및 전용 등록 advisory lock으로 직렬화. 신규 계약 ON은 고객→기기 순서로 잠금(아래 #170 참조). 동일 clientId의 같거나 작은 sequence는 활성 시각을 갱신하지 않는다. 이미 제시된 같은 기기의 ACK는 역순 요청에서도 단조 확정 가능. 다른 기기/고객 ACK는 무효. 기기 내 하나라도 active=true 및 마지막 수락 시각이 15초 이내면 활성, 명시 active=false는 해당 탭에 즉시 반영.
- 앱 활성: PENDING → OFFERED → ACKNOWLEDGED. ACK 전 동일 탭에 같은 ID 재제시, 기존 탭이 비활성이고 다른 탭이 활성인 경우 재제시 가능. FE의 ID 중복 표시 방지 필요. 활성일 때 Web Push 신규 발송권 취득 금지.
- 앱 비활성: PENDING/OFFERED → CLAIMED(커밋) → SENDING(다시 동의/활성/구독/신규성 확인 후 커밋) → SENT/FAILED/UNKNOWN. claim 시각을 CAS 조건으로 사용하고 다른 WAS에서 SKIP LOCKED. 활성 복귀·구독 교체 시 발송 전에는 다시 대기, 동의 철회·신규성 만료는 SUPPRESSED. 이미 SENDING으로 넘어간 네트워크 요청을 취소하거나 도착한 OS 알림을 회수할 수는 없다. 공급자 응답 유실/프로세스 중단은 UNKNOWN, 60초 경과 미확정 권한도 UNKNOWN. 자동 재전송하지 않으므로 DB 수준 중복 발송권은 방지하되 전송 손실 가능성은 존재한다. SENT는 공급자 HTTP 수락이지 실제 스마트폰 표시 증명 아님.
- 404/410 및 브라우저 만료 시 해당 구독 비밀 정리. 구독 갱신 경쟁에서는 이전 암호문과 일치하는 경우만 정리한다. DELETE는 기기 시스템 푸시 구독만 해제, 급여 알림 동의/앱 알림 유지. FE #82는 명시 로그아웃·계정 변경 시 기존 JWT로 DELETE와 브라우저 unsubscribe를 시도한다. 실패/만료 JWT 및 이미 전송 중인 요청의 회수는 보장되지 않으므로 실기기에서 검증한다. 구독 endpoint를 다른 고객에게 자동 인수시키지 않는다.
- 활성화 기준 APP_PUSH_NOT_BEFORE 이상이고 최근 5분 이내, 기기 등록 이후의 PENDING만 전달. OS는 해당 구독 등록 이후 원천만 발송. 기존 PENDING은 소급 발송하지 않는다. 전송 TTL 60초. 5분 창이 닫힌 새 알림은 기기 결과를 요약해 기존 원천의 SENT(앱 ACK 또는 공급자 수락)/FAILED(실패 또는 불명)/SUPPRESSED로 확정. 과거 원천 불변. 선택한 신규성 5분은 미확정 검토 정책으로, 12/08 촬영 이후 기능 활성화 전 FE·PM과 합의한다.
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

신규 3개 테이블(초기 0행), 23개 컬럼 추가. 기존 39개 업무 테이블 및 금융 원천 값/독립 검산 변경 없음. schema_model.json, ERD, 사전, 참고 DDL, JPA 매핑 및 Seed/backup 검증을 같은 후보에 정합화. **기존 DEV ddl-auto=validate에서는 기능이 OFF여도 신규 엔티티 테이블이 없으면 기동 실패할 수 있다.** 자동 배포/머지 전에 두 WAS 중지·대상 및 기존 스키마 39/642 및 #153의 정확한 CHECK 확인·기존 DB 전체 백업 및 격리 복원 확인·팀 승인 후 [추가 DDL 검토안](../erd/changes/20261207_pwa_push_additive_review.sql)만 적용. 직접 적용/기존 데이터 삭제/전체 초기화 금지. 새 DB 42/665 스키마 및 기존 금융 행/제약/권한/검증 확인 후 동일 SHA 이미지로 WAS 기동. 변경 SQL은 실제 적용 전 격리 DB에서 검증해야 하며, 기존 archive(39 테이블)는 그대로 새 이미지에 사용 불가. 최종 동일 SHA의 표준/입금 전 날짜별 archive를 다시 만들거나 승인된 별도 스키마 적용 후 검증한다. #70/#129 운영·복구 절차 준수. 이전 시연을 유지하려면 이 PR은 미머지·미배포 상태로 유지한다. #153은 develop 41e4e1c에 머지됐다. 본 후보는 해당 기준선 39/642 → 42/665로 정합화했으며 `allocation_plan.unallocated_amount`와 #153 CHECK, 금융 계산 및 독립 검산 fixture를 보존한다. 추가 DDL은 39/642 및 정확한 #153 CHECK 확인 후에만 적용한다. 구 39/641은 거절하며, 기존 테이블/행은 수정하지 않는다. CI에서 빈 격리 DB의 39/642 재현→잘못된 대상 거절→추가 DDL 적용→재실행 거절→전체 카탈로그 대조를 수행한다. #146/#150 등 후속 변경이 있으면 최신 develop 재대조 및 최종 SHA 검증 필요.

## 검증 계획

- 일반 Gradle/기존 금융·AI 회귀 CI, RFC 벡터·주소 검증·저장 암호화 테스트.
- 격리 PostgreSQL 실제 2 연결: 순서 역전·탭 활성·ACK·과거 제외·롤백·발송권 경쟁·OFF·소유권·만료 정리·발송 직전 재검증. 기존 인증 테스트에 JWT/OFF HTTP 계약 추가. 기존 Seed 검증 재실행.
- 두 WAS 동일 설정, 실제 HTTPS FE #82 및 Android Chrome 설치/구독. 알림 ON/OFF, 앱 사용·홈 이동·종료·잠금, ACK 전 종료, 복수 탭/기기, 로그아웃·계정 전환(서버 DELETE 실패/late 요청 포함), 재구독, VAPID 미설정, 404/410 및 통신 실패. 기존 PENDING 소급 발송 없음. P01 수동·P02 신규 입금, 기존 금융 분석/승인/실행 회귀. 기기 OS 전달, 금융 계산, 성능과 배포는 실제 증거로만 성공 표시.
- 초기 데이터 및 기존 독립 금융 기대값 유지. 실제 외부 푸시 호출은 승인된 실기기 합성 시연만. 통합 전 Draft 유지.

참고 표준: [RFC 8291](https://www.rfc-editor.org/rfc/rfc8291), [RFC 8188](https://www.rfc-editor.org/rfc/rfc8188), [RFC 8292](https://www.rfc-editor.org/rfc/rfc8292).

## FE 일괄 공유 목록 (미전달)

- #140/#154 ↔ FE #82: API-34~37 제안, 429 PUSH_DEVICE_LIMIT_REACHED 처리, 기존 403 소유권 오류, 신규 알림 5분/TTL 60초 합의, 동일 ID 중복 표시 방지/ACK, 구독 해제 및 로그아웃·계정 전환 오류 처리.
- DEV HTTPS 및 실제 기기 통합 이전에는 연동 완료로 표시하지 않는다. 12/08 촬영에는 이 PR을 포함하지 않고, 최종 기능 보고 시 일괄 전달한다.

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

최신 DB 스키마·HTTPS/egress·FE 준비 및 기존 승인 게이트 확인 후 기존 배포 경로로 WAS를 재생성한다. JWT로 GET /api/v1/push/config에서 enabled=true 및 공개키 응답만 확인하고 실제 PWA 수신을 검증한다. 기본 OFF 및 모든 설정 검증 규칙은 그대로이며 미설정 상태에서 기존 금융 기능과 DB 정책을 바꾸지 않는다. 이 과거 키 생성 절차 자체는 앱 내부 알림을 켜지 않는다. 최신 #205에서는 앱과 OS를 분리하여 둘 다 기본 OFF로 둔다.

## #170 신규 약관과 전달 권한 (12/08 검토안)

- 신규 약관 계약 ON에서만 현재 서비스 및 3기관 동의 상태(기존 #139 검증)와 기존 급여 알림 선택을 함께 확인한다. OFF의 기존 동작 유지. 구독/heartbeat/발송권 획득/SENDING 전환에서 검증하며, 마지막 새 동의의 DB 시각 이후 생성된 알림만 전달한다. 과거 접수 키 재전송은 동의 세대를 복구하지 않는다. 별도 DB 컬럼/외부 API/스키마 변경 없음.
- 고객 행 잠금 → 기기 행 잠금 순서로 동의 변경과 전달 권한을 직렬화한다. 신규 계약 ON의 발송권 탐색은 고객 행 SKIP LOCKED, 이후 기기 행 잠금 및 현재 상태를 재검증한다. 구 계약은 기존 기기 SKIP LOCKED 유지. 유효하지 않거나 새 동의보다 오래된 미완료 기기별 전달은 SUPPRESSED 처리하며 미생성 전달도 후보 창 안에서 억제 기록을 생성한다. 기존 알림 원장 및 기기별 완료 증빙은 삭제하지 않는다. 기존 5분 창·요약 종료·ACK·중복 제어는 유지한다.
- 이미 반환된 앱 알림 또는 SENDING 커밋 이후의 외부 발송은 회수할 수 없다. 이후 상태는 원래 결과로 기록하고 재전송하지 않는다. 알림 수신 설정은 변경하지 않으며, ON에서 heartbeat의 notificationsEnabled는 현재 전달 가능 여부(수신 설정과 약관 효력)이다. 금융조회·배너·수동 배분 및 영구 실행 이력은 변경하지 않는다.
- **미확정 PM 합의 사항(활성화 전):** (1) 서비스 약관뿐 아니라 은행·카드·증권 3기관 모두 현재 유효해야 월급 알림을 전달하는지, (2) 새 동의 세대 이전의 대기 알림을 재동의 후에도 소급 전달하지 않는지. 현재 구현은 보수적 검토안이며, 합의 전 신규 계약/PWA 동시 운영 승인을 하지 않는다. FE의 notificationsEnabled 처리와 #115 연동도 별도 합의한다.
- **잠금 경합/부하:** 5초 heartbeat 자체가 OFFERED 응답을 만들 수 있으므로, 비잠금 조회만으로 바꾸면 확인 이후 철회 커밋→제시가 가능한 경합이 발생한다. 이번 변경에서는 고객 행 잠금을 유지한다. ON의 매 heartbeat는 기기 잠금 전에 고객 행 FOR UPDATE 및 기존 consentStatus 내부의 동일 행 잠금/저널 검증을 수행한다(동일 트랜잭션의 재잠금이나 추가 SQL 비용은 존재). 구독·claim·beginSend도 같은 순서다. 외부 통신은 잠금 밖. 설정/동의/분석과 대기 가능하며 OFF와 동일 부하를 보장하지 않는다.
- **운영 전 필수 검증:** 두 WAS에서 동일 고객의 복수 기기/탭 5초 heartbeat와 설정 저장·동의 철회/재접수·분석 진행을 병행한다. OFF와 ON의 heartbeat/업무 API p50/p95/p99, DB 잠금 대기·커넥션 사용량·타임아웃/교착·오류율 및 알림 제시 누락/중복을 비교 기록한다. 수용 기준은 팀과 사전 합의하며 현재 실측 결과 없음. 경합이 허용 범위를 넘으면 빈 heartbeat 경로 최적화와 실제 제시 직전 잠금/재검증을 별도 검토한다. 권한 경계는 약화하지 않는다.
- 격리 PostgreSQL 기존 8건 + 고객 잠금 경계 1건(두 연결 claim SKIP LOCKED와 heartbeat 잠금 timeout/철회 후 제시 차단) 및 실제 신규 약관 4건을 필수 CI로 검증한다. #140/#161 실제 기기/부하 검증 전 완료 처리하지 않는다. 실제 외부 호출/DEV 설정은 변경하지 않는다.
