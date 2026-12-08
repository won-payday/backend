# #206 학생용 익명 방송·접속 관측 (검토 후보)

## 목적과 분리 경계

학생의 공개 /demo 체험은 실제 금융·가입·인증·AI API 0회 정책을 유지한다. 허용되는 새 요청은 발표용 익명 heartbeat 한 가지뿐이다. 실제 고객의 월급 지급은 #205, 고객 초기화는 #67, QR·PC 접속은 #196, 학생 Mock의 금융/AI 상태는 FE #149 소유다. 이 서버는 금융/AI 서비스, 실제 고객 JWT 및 고객 repository에 접근하지 않는다. 공지는 실제 고객이나 OS 푸시로 발송하지 않는다. 관리자 FE의 "둘 모두" 급여 체험은 REAL 지급과 학생 신호를 명시적으로 나누어 실행·결과 표시한다(분산 원자 성공 보장 없음).

현행 FE의 검산 P01 자료에는 이미 월급이 들어 있다. SALARY_START는 **금액 없는 급여 배분 체험 시작** 신호로 취급한다. 서버는 학생 계좌·거래·원금/금액을 받거나 만들지 않는다. 향후 FE가 별도 검산한 입금 전 fixture를 사용하는 경우에만 FE 내부에서 그 로컬 이벤트를 구현할 수 있다. 중복 입금 금지. RESET은 서버 금융/고객 DB가 아닌 각 학생 탭의 로컬 Mock 초기화 요청이다. 최종 UI/공지 수신 정책은 팀 확인 및 FE 연동 필요.

## 저장/권한 및 활성화

- 기존 PostgreSQL 17에 `presentation_state` 1테이블, 4컬럼, 초기 0행(43/670 후보). JPA Entity와 기존 DB 검증 기준을 사용. 기존 42/666 고객·금융·알림 자료와 FK 없음. 단일 PK=1, 행사 UUID, 만료 시각, 최대 512KiB 버전 1 JSON. 새 인프라/라이브러리 없음.
- JSON 상태는 행사 내 난수 기기 UUID의 SHA-256(eventId 포함), 마지막 서버 DB 관측 시각, 최대 24개 방송, 각 기기의 방송 당시 대상/응답 제공/ACK 상태, 초당 요청 상한. 원문 기기 UUID, IP, 이름, 고객 ID, 금융·AI 데이터, 쿠키, 키, 관리 자격 저장 금지. 운영자는 집계와 행사 한정 96비트 가명 선택 ID, 온라인 추정 및 마지막 관측 시각만 본다. 원문 UUID 및 전체 SHA-256은 공개하지 않는다. 접속 목록은 학생 실명/출석 증빙이 아니다. 기기 해시는 가명값이며 인증이나 실제 사람 수가 아니다. 행사에 한정해 ACK 집계를 유지하고 25초 초과는 접속 추정에서 제외한다.
- 두 WAS는 동일 PostgreSQL 행을 lock + 짧은 transaction으로 직렬화한다. 유효한 다른 행사 UUID/종료 시각을 덮어쓰지 않는다. 공유 DB 시각으로 승인 시작~종료를 검사. 서버 clock과 DB 모두 유효해야 한다. 종료 이후 조회/변경 거절, 60초 주기의 전용 만료 worker가 운영 상태 행만 삭제한다. 서버가 중지된 경우 다음 정상 기동 후 purge. 같은 행사 ID 재사용 금지. 실제 고객/금융 데이터 및 외부 푸시 테이블 삭제 없음.
- 관리자 #205와 동일한 별도 Bearer, HTTPS·승인 Origin·X-Payday-Admin:1. 고객 JWT, QR, 기관 키로 방송 불가. 익명 경로는 HTTPS, 정확한 Origin, X-Payday-Guest:1, Fetch-Site same-origin(없어도 Origin 검증), Authorization 금지, URL query 금지. 쿠키/JWT를 해석하지 않음. 공개 응답에 운영자 requestId/서명/집계/가명 hash 미노출. 모든 응답 no-store.
- 기본 OFF: APP_PRESENTATION_ENABLED=false, APP_PRESENTATION_ACCESS_CONTROLS_APPROVED=false, APP_PRESENTATION_EVENT_ID= (새 소문자 UUIDv4). 별도 #205 관리자 활성 및 운영 기간/HTTPS Origin/자격 승인도 필요. 실제 동의·Gateway·FE 검증 전 켜지 않는다. 두 WAS는 동일 이벤트 ID·종료 시각·origin 및 관리자 설정, DB 대상/권한을 사용한다. 행사 종료/장애 시 OFF. 운영자 키/실제 학생 식별자 GitHub/FE 번들 금지.
- Entity 추가로 **OFF여도** Hibernate validate에 테이블 필요. 실제 DEV 변경 승인·대상·백업/격리 복원/권한 검증 전에 머지 또는 자동 배포하지 않는다. [검토 DDL](../erd/changes/20261209_presentation_state_additive_review.sql)은 격리 DB 전용이며 자동 실행되지 않는다. 기존 고객 이력은 보존.

## 요청 한도

| 항목 | 값 |
| --- | --- |
| 학생 heartbeat | 추천 10초 + jitter, 같은 난수 기기 3초 미만은 429 |
| 접속 관측 | 최근 25초, 탭 활성 시만 보내도록 FE 구현 |
| 행사 기기 최대 | 300개 서로 다른 UUID / 행사(종료까지 집계용 유지) |
| 방송 최대 | 24개 / 행사, 만료된 방송도 멱등/감사 집계 위해 포함 |
| 익명 서버 선제 제한 | WAS당 초당 60요청 및 최대 동시 4건 |
| DB 수락 제한 | 행사 공유 최대 40건/초, DB 잠금/문장/트랜잭션 timeout |
| 요청 바이트 | heartbeat 4096, preview 8192, confirm 12288 |
| 예약 | 즉시 또는 현재부터 900초 이내; 행사 종료 전 |
| 공지 TTL | 30~900초, 행사 종료 이내 |
| 상태 신호 TTL | 행사 종료까지, 최신 reset 이후 salary만 표시 |
| 확인권 TTL | 120초 및 행사 종료 이하 |

이 수치들은 초기 검토 상한이지 실제 300명 SLA가 아니다. Gateway에서 정확한 경로/IP/전역 빈도·동시·본문·요청 시간·캐시·TLS 종료/신뢰 헤더를 별도로 강제. 교실 NAT를 고려한 IP 및 전역 상한 합의, 직접 WAS 우회 차단. 네트워크/DB timeout/429 시 jitter+backoff, 금융 경로와 별도 관측·부하 확인. 기기 난수 임의 생성/위조로 접속 수 조작 가능하므로 출석·보안 인증·정확한 사람 수로 사용 금지. 300개 상한 도달 시 운영자는 더 이상 새 기기가 수락되지 않을 수 있음을 표시하고 임의 기존 금융 데이터 초기화 금지. 운영 승인 없이 전역 제한을 완화하지 않는다.

## API

공통 응답 `{success,data,error}`, [OpenAPI](presentation-openapi.yaml). 고객 공개 API 번호/Swagger에 섞지 않는다.

| Method / path | 주체 | 의미 |
| --- | --- | --- |
| POST /api/v1/presentation/heartbeat | 익명 학생 | 세션 관측, 현재 행사 상태, 수락한 ACK |
| GET /api/v1/internal/admin/presentation | 관리자 | 접속 추정 수 및 전체 방송 결과 |
| POST /api/v1/internal/admin/presentation/preview | 관리자 | 명령/시각/TTL 검증 및 온라인 추정/서명 확인권 |
| POST /api/v1/internal/admin/presentation/confirm | 관리자 | 확인권 검증 및 명령 1회 수락 |

heartbeat 요청 키는 정확히 deviceId(UUIDv4), eventId(UUIDv4 또는 null), acks(배열, 최대 24개, 중복 금지). 예시:
```json
{"deviceId":"00000000-0000-4000-8000-000000000001","eventId":null,"acks":[]}
```
실제 FE는 crypto.randomUUID로 생성하고 고정 예시 UUID를 사용하지 않는다. 공개 응답 reset(최신 유효 RESET) 및 salarySignal(reset 이후 최신 유효 SALARY_START)은 nullable, announcements는 유효 공지 배열. 응답의 행사 UUID+id(1~24)를 적용 표식으로 사용. eventId가 다른 요청의 ACK는 무시. 기존 offered 증빙이 있고 해당 이벤트 종류에 맞는 outcome만 수락. 동일 ACK는 멱등; 만료 이후 새로운 ACK는 거절, 이미 수락한 ACK는 재수락 가능. 단일 기기 공유 UUID의 여러 탭 중 어느 하나의 ACK도 기기 처리 확인에 불과하다.

```json
{"requestId":"00000000-0000-4000-8000-000000000002","kind":"ANNOUNCEMENT","title":"발표 안내","body":"잠시 후 체험을 시작합니다.","startsAtEpochSeconds":null,"ttlSeconds":120}
```
관리자는 실제 새 UUIDv4 requestId 사용. ANNOUNCEMENT는 제목 80/본문 500 UTF-16 단위 이내, 비어 있거나 제어 문자/각괄호 등 HTML 입력 거절, FE plain text로만 렌더링. 개인 정보·내부 접속정보 입력 금지. SALARY_START/RESET은 title, body, ttlSeconds 모두 null; 임의 금액/개별 고객·기기/URL/HTML 금지. 일반 공지는 `studentIds` 선택 배열(최대 100개, 중복/미등록 ID 거절)을 추가로 받을 수 있다. 생략/빈 배열은 전체이며 RESET/SALARY_START는 전체만 허용한다. 선택 공지는 지정한 ID의 heartbeat 응답에만 포함되며, 해당 학생이 재접속해도 유효 기간 내에만 받는다. 관리자 미리보기는 선택 대상 중 온라인 추정 수를 반환한다. 알려진 학생만 선택할 수 있고, 행사 종료 시 가명 목록도 만료된다. startsAtEpochSeconds=null 즉시, 지정 시 해당 UTC epoch seconds. 실제 예약 시간이 지나면 새로운 preview 확인 필요. preview 응답의 온라인 수는 확정 수신자 수가 아님. confirm은 {ticket}만 받는다. 서명된 확인권은 기밀 저장소 아님; 메모리만 사용. 같은 requestId와 동일 내용이면 기존 이벤트 반환, 다른 내용 409, 이벤트 목록에서 requestId로 응답 유실 복구 후 재확인. 120초 만료 시 새 preview. #205 지급 티켓과 종류·행사 ID 대조로 혼용 거절.

예약은 다음 heartbeat 또는 관리자 현황/명령 처리 시 도래한 이벤트를 DB 잠금 안에서 게시한다. publishedAt은 관측 가능한 실제 게시 시각(예약 시각과 다를 수 있음), 아무 관측 없이 TTL이 끝난 공지는 EXPIRED(게시 없음). 동일 예약 시각은 id 순서. 대상 수는 게시 당시 25초 이내 관측 기기 스냅샷. offered는 해당 기기의 응답에 이벤트를 포함했다는 서버 상태, 실제 수신이나 표시 보장 아님. ACK는 클라이언트 자체 처리 보고(APPLIED, DISPLAYED, SUPPRESSED)로 인증된 사람/읽음 보장이 아니다. unconfirmed=targets-acknowledged, lateAcknowledged는 게시 당시 대상 밖의 기기가 이후 ACK한 수. 일반 공지 미동의 선택 시 SUPPRESSED로 ACK, 급여 알림 미동의 시 배너 표시하지 않고 로컬 체험 신호 적용 후 APPLIED, RESET은 APPLIED. 수락·제공·표시·미확인/만료 구분. 운영 감사 상태는 행사 내 유지, 종료 시 운영 상태 삭제; 방송 수락/재시도 로그에는 event ID, broadcast ID, 종류/상태만 기록. 원문 공지/해시/키/IP/개인 식별자 기록 금지.

## FE 인수 조건

- 별도 same-origin native fetch, credentials omit, cache no-store, 10초+랜덤 지연, 활성/단일 리더 탭과 브라우저 단위 난수 공유(localStorage, 저장 차단 시 문서 임시 UUID). 다른 모드의 실제 JWT/쿠키/adapter 또는 SW 캐시와 공유 금지. /demo 종료 시 polling 정지. 앱 자체는 OFF/오류에도 Mock으로 작동; 방송/접속 미확인 표시, 임의 REAL fallback 금지.
- reset과 salary는 eventId/id 기반으로 로컬 저장/적용(초기화 후 reset 표식은 별도 유지), 최신 reset을 먼저 적용 후 salary, 오래된 이벤트 재적용 금지. 탭마다 Mock 상태가 다른 기존 구조에서는 각 탭이 reset을 적용하고, 공유 기기 ACK가 탭 전체 성공을 증명하지 않음을 명시. 공지의 별도 수신 정책 승인 전 표시 기본 OFF, 학생 선택/안내 필요. 금융 상태와 알림 동의의 독립 유지, 외부 OS Push 금지. 이벤트 응답은 텍스트 렌더링, innerHTML 금지.
- 기존 학생 P01 월급 상태/검산 데이터 불변. 전송 금액 없음, SALARY_START는 체험 시작 안내만. 실제 관리자 "전체 급여"는 별도 #205 지급 결과와 학생 신호 수락을 분리. FE #149/#212 연동 및 실제 두 WAS/Gateway/기기 테스트 미수행.

## 검증

단위 엄격 JSON/크기/기기 난수, 관리자/익명 권한 분리, 로컬 제한 테스트. 격리 PG17 통합 테스트는 100개 합성 난수를 20개 단위 병행으로 두 서비스 인스턴스에 분산, 공유 DB 상태/대상·ACK·예약/중복/서명 변조·충돌/만료/reset/설정 불일치·해시/기존 금융 row count 불변 확인. HTTP 보안 경로 일부 MockMvc 통합. 실제 분리 WAS, 실제 Gateway/FE 다중 기기 부하·외부 모델 0회 네트워크 검증, 실제 운영 승인/DDL/배포는 별도. 신규 테이블 0행 기준 Seed/스키마/백업 검증 유지.

### 학생별 목록·대상 공지 보완

관리자 GET의 `students`는 `studentId`(행사별 24자리 소문자 hex 가명), `online`, `lastSeenAtEpochSeconds`를 반환한다. 목록은 온라인 우선, 최근 관측 순이다. 익명 heartbeat 응답에는 이 목록과 가명 ID를 포함하지 않는다. 공지 `studentIds`는 서명 확인권에 포함되어 변조/다른 요청 ID 충돌을 거절한다. 예약 시점의 온라인 선택 기기만 대상 집계, 선택된 오프라인 기기는 재접속 후 늦은 ACK로 분리한다. 일반 공지는 학생의 별도 명시적 수신 선택을 유지하며 OS push로 확대하지 않는다. 학생 급여 입금 전 fixture와 실제 화면 연동은 별도 검증 필요. 새 컬럼/테이블 없음.
