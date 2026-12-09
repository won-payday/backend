# 관리자 SSE 변경 신호 설계 검토안 (#220)

상태: Draft / 미구현 / 미승인 / 기본 운영 변경 없음. 2026-12-09.  
관련: #205, #210(병합), #217(병합), #67/#211, won-payday/frontend#285, won-payday/frontend#294, won-payday/infra#32.

## 1. 현행과 범위

기준 develop 594f803. AdminController의 /session, /users, /payroll/preview, /payroll/confirm, AdminAccess의 행사 자격·출처·요청 한도, SecurityConfig의 PRESENTATION_ADMIN 명시 경로, AdminPayrollService의 keyset·소유 원천·지급 검산을 유지한다. FE #283은 활성 탭에서 5초 또는 페이지 수에 비례한 polling; #285는 같은 GET으로 행사 패널을 표시한다. 300행은 50행씩 6개 GET. 여러 관리자가 같은 WAS에 연결하면 읽기 한도와 겹칠 수 있다. 운영 실측 아님.

목표는 관리자에게 *변경 가능성*만 전달해 성공한 GET 목록으로 수렴시키는 것. 이벤트에 사용자 ID·이름·계좌·금액·AI 원문·관리자 자격을 넣지 않는다. 기존 승인/금융 경계, 학생 고정 AI, 초기화 권한 변경 없음. 신규 Redis·메시지 큐·DB 테이블은 기본 범위 밖.

## 2. 제안 API (합의 전 정식 명세 아님)

GET /api/v1/internal/admin/events (text/event-stream; charset=utf-8), HTTPS top-level same-origin fetch, 기존 Authorization: Bearer, X-Payday-Admin: 1, 기존 Origin/Fetch Metadata 검사 및 no-store 유지. 고객 JWT/쿠키, 기관 토큰, query token으로 접근 금지. 허용 목록에 GET 한 경로만 추가 검토. 범용 /admin/** 허용 금지. 기존 요청 한도 및 별도의 동시 연결/재연결 한도. ASYNC dispatcher 및 장수 연결의 Spring Security 검증을 별도 테스트. 스트림 열기 전에 일반 JSON envelope 오류; 인증 실패/만료/중지 401/403/503은 기존 FE 잠금과 동일. SSE만 OFF 또는 구버전은 404 후보(기존 서버 403 등 혼합 버전은 /session 재확인 후 호환성 판단, auth 오류 무조건 숨기지 않음). 429는 재연결/조회 폭주 금지. 개별 스트림 만료·연결 수 제한·DB listener 장애 시 종료, 연결 정리. no-store, X-Accel-Buffering: no 후보, Gateway 경계 별도 승인. CORS/보안 필터 완화 금지.

제안 이벤트 예시 (한 프레임은 빈 줄 종료):
```text
event: ready
data: {"v":1}

event: invalidate
data: {"v":1}

event: keepalive
data: {"v":1}

```
- ready: 이 WAS가 shared listener를 구독했고 스트림 등록 성공. FE는 매 ready 후 새 전체 조회. 기존 데이터가 신선하다는 증거 아님.
- invalidate: 목록 또는 상태 변경 가능. 구체 ID/변경값 없음. 동일 이벤트 반복/순서 역전/유실 가능. DB GET만 정답.
- keepalive: 최대 10~15초 간격 후보, 인증/행사 재확인 및 연결 유지; 사용자 접속 신호와 별개. 인증 종료 시 종료, 행사/비활성 상태는 GET /session으로 재확인. 최대 스트림 수명 후보 5분 및 행사 만료 상한, 재연결 시 재인증. 팀 승인 후 수치 확정.
- Last-Event-ID 및 재생 로그 미제공. 임의 payload/토큰/개인정보를 로그에 기록하지 않음. 프레임 길이 제한(예: 1KiB), 서버의 고정 이벤트만 허용. 새로운 JSON 조회 계약은 변경하지 않는다.

## 3. 서버 전달 및 상태 변화

1. 실제 DB commit 이후 best-effort 무데이터 신호: DB 트랜잭션 밖의 bounded dispatcher에서 공유 primary에 parameterized SELECT pg_notify('payday_admin_roster_v1', '1'). 롤백은 발행 금지. 외부 발행 실패/프로세스 종료가 성공한 금융 거래 응답을 실패/rollback으로 바꾸면 안 된다. 예외 격리 및 제한된 큐에서 coalesce/overflow dirty 표시. 실패/유실은 주기적 정합성 GET으로 보완. 이벤트 보존이나 exactly-once를 주장하지 않는다.
2. WAS별 전용 PostgreSQL 세션 하나에서 LISTEN payday_admin_roster_v1. 모든 WAS가 같은 primary/DB를 사용해야 한다. PGConnection#getNotifications(timeout) 후보, 기존 build.gradle의 PostgreSQL은 runtimeOnly이므로 직접 타입 import를 위해 동일 관리 버전의 compile visibility 조정이 필요할 수 있다. 새 의존성/설정 수정 전 팀 승인. reflection, 일반 업무 pool 연결에 장시간 LISTEN/NOTIFY 상태 남기기, DB 세션 무제한 사용 금지. 운영 계정 권한과 연결 예산을 Infra #32와 확인.
3. 연결당 bounded mailbox로 같은 신호를 합치고 한 느린 브라우저가 전체 listener를 막지 않도록 제한된 executor/송신 timeout, max subscribers, completion/error/timeout/disconnect에서 unregister. SseEmitter/async executor 후보; Servlet filter async 지원 및 보안 재검증. listener health 불확실하면 ready를 보내지 않거나 스트림 종료. DB failover/재배포 시 backoff+jitter 재구독 후 ready/GET. 앱 OFF 시 listener와 executor 시작하지 않음.
4. 기존 목록의 데이터 변경 지점: SignupProvisioner의 일반/학생/공통 QR 가입, SetupReceipts의 설정 완료와 동의 변경, analysis_session 저장 상태/만료/삭제, allocation_plan 확정, DemoPayrollDepositService/PayrollEvents의 지급·알림 상태, 초기화의 승인 성공(별도 #211). 각 실제 트랜잭션 경계/rollback 테스트 후 연결. 앱 전체 조회 SQL/금융 테이블을 트리거로 무조건 감시하지 않는다.
5. 접속 관측: 기존 AdminPayrollService가 heartbeat의 active 및 15초 ONLINE, 60초 RECENT/OFFLINE, 기록 없음 UNKNOWN을 판단한다. 매 heartbeat마다 전체 목록 조회/신호 금지. 신규 관측/활성 변화·만료 경계만 감지하는 공유 상태 기반 집계 또는 제한된 dirty signal 후보를 비교하고 구현 경계를 확정한다. heartbeat 없이 시간이 흐르는 ONLINE→RECENT→OFFLINE/분석 만료는 자연 발생하므로 만료 경계 타이머 또는 제한된 주기적 reconciliation 필수. 강제 종료 즉시 감지는 보장하지 않는다. 실제 접속 사람 수가 아님.
6. 후보 APP_ADMIN_SSE_ENABLED=false와 별도 승인 조건/FE 빌드 플래그. 운영 설정/스키마·Gradle·Gateway 변경 없는 현재 Draft. 기존 polling은 독립 운영 기능으로 유지한다.

## 4. FE 연동과 요청 예산

한 관리자/활성 독립 탭당 스트림 1개, ready 후 GET; invalidate는 debounce(예: 250~500ms) + in-flight 하나 + trailing dirty, 전체 keyset 완료 이후 반영. 최소 갱신 간격은 실제 읽기 한도·페이지 수·동시 관리자와 함께 조정. 안정 SSE 연결에서도 reconciliation GET 예: 30초 후보 및 만료 경계 조회. 신호 폭주 시 full roster API 요청 수/429를 측정하고 polling보다 부담이 높으면 조정. 스트림 장애 시 기존 5초/페이지 적응 polling으로 전환; 인증/429/기존 GET 실패는 기존 정지 정책. 확인창·지급·초기화 중 새 데이터로 확인권을 교체하거나 자동 지급하지 않으며 안전한 시점에 재조회. 기존 #283 알림, #285 미관측·행사 증빙 처리 유지.

## 5. 구현 순서 및 검증 (모두 미수행)

| 단계 | 작업/검증 |
|---|---|
| BE-A | API/권한/동시 연결 및 driver/자원·feature OFF 계약 승인; 경계 단위/MockMvc async 테스트 |
| BE-B | listener·publisher 격리 PostgreSQL 17 2개 애플리케이션 컨텍스트(같은 DB) 검증; commit/rollback/중복/유실/DB 장애/해제/slow consumer |
| BE-C | 가입·설정·접속 전환·분석·지급 이벤트 출처별 독립 검증; 실제 금융 원장/고객 불변 및 API-33/관리자 회귀 |
| FE | FE #294와 ready/invalidate/keepalive 및 fallback/인증/작업 경계 실제 통합; PC 360~430px 및 관리자 독립 탭 |
| Infra | #32에서 실제 Gateway buffering/cache/timeout/HTTPS·두 WAS listener·배포 및 복구 검증 |
| 부하 | 승인된 격리 환경에서 합성 300명(심사위원 4명 포함)·6페이지 이상, 관리자 1~2명, 10분 이상 가입/heartbeat/지급 혼합; 기존 polling과 SSE 비교 |

부하 검증: committed 변경→성공한 전체 roster UI의 p50/p95/p99/max 지연(제안 p95 2초 이내, rate limit/네트워크 포함해 팀 SLO 협의), 실제 GET 수·스트림 수/재연결 횟수·SQL/DB CPU/연결/lock wait·WAS executor/memory·429/5xx/timeout·누락/중복·승인/원장 불변. 6페이지 전체 조회 및 고부하 coalesce, 15/60초 경계와 reconnect 수렴 따로 기록. 이전 #205 부하 gate 대체 아님. 실제 동시 환경/CI/팀 리뷰/운영 승인 전 Ready/ON 금지.

## 6. 롤백과 미결정 사항

SSE flag OFF/이전 이미지로 복귀하면 기존 polling. 기존 고객·DB·금융 이력을 수정/삭제하지 않는다. listener/stream 자원 해제 및 GET 재조회 확인. 결정 필요: 동일 driver compile scope, 전용 연결/권한, async 수명/한도·주기·SLO, 정확한 heartbeat 전환 감지, 혼합 버전 오류 분류, Gateway 설정, 운영 활성화 시점. 실제 운영 서버, 최신 내부 기획 원본, DB 실부하 미확인. 이 문서만으로 API 구현·실시간 작동·배포 완료를 선언하지 않는다.

## 7. #221 최초 구현 후보 (이 섹션이 이전 제안과 다르면 우선)

- /events 인증 GET 한 경로, request attribute에만 async security context 유지. SSE OFF/승인 누락 404, listener 미확인 409 ADMIN_SSE_UNAVAILABLE, 기존 auth/429 유지. WAS당 writer 4개(SynchronousQueue로 대기열 없음), 5분/행사 만료 상한, 10초 keepalive, 250ms 상태 확인. DB 장애/종료 시 stream 종료. 실제 Gateway async 보안/종료 실측 필요.
- 기존 PostgreSQL runtimeOnly를 동일 관리 버전 implementation으로 전환(새 아티팩트/버전 없음, 팀 compile scope 승인 필요). 별도 DriverManager 연결 1개/WAS, auto-commit LISTEN 및 pg_notify, 500ms 신호 합치기, 연결 실패 0.5~10초 backoff. 기존 datasource URL/credentials 재사용; 운영 연결 설정·primary/권한/timeout 확인 전 OFF. 업무 pool 장기 점유 없음. 세션 종료/배포 시 자원 검증 별도.
- SignupProvisioner, SetupReceipts/SetupMutationService, PayrollSettingsService, DemoPayrollDepositService, AnalysisRunStore의 생성/상태/삭제, ApprovalExecutionService, PushService 구독 및 실제 ACK/발송 결과에서 동일 거래당 afterCommit 1개, 비동기 pending 플래그. rollback은 신호 없음, 금융 결과/DB 변경 없음. 등록 이외 SQL 직접 수정·push sweep 상태/분석 TTL·초기화(#211) 등 미연결은 주기적 GET에서 수렴. 아직 모든 업무 변이 출처를 exhaustive 보장하지 않는다.
- 접속은 활성 SSE writer가 있고 in-app flag ON일 때만 전용 연결에서 최대 2초마다 공유 DB의 고객별 상태(ONLINE 15초, RECENT 60초, OFFLINE/UNKNOWN)를 해시 비교, 다른 WAS의 heartbeat 및 시간 경계 감지. lastSeenAt 변화마다 신호를 보내지 않으며 주기적 GET으로 시간 표시 갱신. 서버가 상태를 직접 제공하지 않고 GET만 정답. 쿼리 비용/전체 계정 범위 실측 필수. 2초 간격은 실측 전 후보.
- 격리 CI에 독립 실제 PostgreSQL 두 listener/commit·rollback/스트림 frame 및 고객별 접속 전환 검증, OFF no-op 및 실제 기존 auth 경계 회귀 추가. 최신 CI/실제 두 WAS+Gateway, 300명 부하, 팀 승인 미완료. APP_ADMIN_SSE_ENABLED=false, APP_ADMIN_SSE_APPROVED=false 기본. 운영 환경/스키마/실제 데이터 변경 없음.

## 8. 12/09 3a648bb 리뷰 후속 (현재 구현 기준)

- 승인 근거: 2026-12-09 백엔드 담당 사용자로부터 동일 PostgreSQL 드라이버의 runtimeOnly→implementation 및 SSE 적용 승인 완료 전달을 받았다. 실제 승인자 성명/역할·승인 일시·승인 원문은 확인하지 못했으므로 별도 기록 필요(전달 날짜를 승인 날짜로 확정하지 않는다). 신규 라이브러리/버전은 없지만 AGENTS 의존성 변경 승인 대상임을 유지한다.
- SecurityConfig의 전역 저장소를 RequestAttributeSecurityContextRepository + requireExplicitSave(true)로 명시. 최초 인증에 성공한 GET /events만 JwtAuthenticationFilter에서 저장하며 동일 서블릿 요청의 async redispatch 복원 용도다. STATELESS, 고객 JWT/기관/일반 관리자 요청의 기존 매 요청 인증 유지. 세션/쿠키/독립 요청으로 자격 저장 없음. 일반 관리자 경로 및 독립 요청 미저장·재인증 회귀 추가.
- 공통 AdminAccess.admit(false)는 WAS당 분당 120 GET(구독도 포함) 유지. 인증/공통 GET 제한 뒤 writer 4개 초과만 HTTP 429 ADMIN_SSE_STREAM_LIMIT로 구별. FE #295는 이 정확한 코드에만 조용한 polling 복구 및 15초 이상 재연결 대기, ADMIN_RATE_LIMIT/미확인 429 및 GET /users 429는 기존 중지·수동 확인 유지. 500ms 신호 자체를 전체 roster GET과 1:1로 연결하지 않으며 FE 페이지당 1.5초 하한, SSE 빌드의 fallback도 같은 하한 적용. 300명=6페이지, 9초 하한, 두 관리자 지속 순회 약 80 GET/min 후보; 최초 조회·정합성·재연결·수동 갱신/탭 등의 추가 요청과 고정 분 버스트 때문에 120 미만 보장 아님. 실측 및 Gateway 전역 한도 확인 필수.
- 유휴 keepalive 10→5초, invalidate 송신 시 유휴 타이머 재설정. 오류/완료 callback 및 writer 종료 확인은 기존대로. 실제 TCP/프록시/OS 연결 종료는 다음 송신에서도 감지되지 않을 수 있어 5초 내 슬롯 반환 보장 아님. 슬롯 한도 429와 행사 종료 후 반환/재구독·keepalive의 격리 PostgreSQL 회귀 추가. MockMvc는 실제 네트워크 강제 종료 검증을 대신하지 않는다.
- DriverManager는 공유 datasource URL의 JDBC 옵션과 username/password를 사용하지만 Hikari 전용 data-source-properties/SSL/기타 설정은 상속하지 않는다. Infra #33에서 DEV의 실제 최종 JDBC SSL/인증·primary·timeout·별도 연결 1개/WAS와 pool/DB max_connections 여유를 승인된 비밀 미출력 방식으로 확인하기 전 활성화하지 않는다. SSL 다운그레이드/운영 DB 접근 없음.


## 9. #225 안정성 후속 (이전 구현 설명보다 우선)

- #221 변경 서비스의 선택 필드 주입은 실제 8개 클래스에서 확인했다. 생성자 ObjectProvider 주입으로 전환하며 기존 직접 생성/슬라이스용 생성자는 no-op을 보존한다. 업무 트랜잭션에서만 provider를 안전하게 해석하고 실패 시 주기 조회로 수렴한다. afterCommit/rollback 경계와 금융 산식·저장 계약 불변.
- 접속 fingerprint 관측은 raw in-app flag가 아니라 PushService.inAppEnabled()의 유효 설정 판정을 따르며 활성 stream에서 최대 2초 간격으로만 확인한다. 비활성/잘못된 설정에서는 fingerprint 조회·신호를 하지 않는다. 선택적 provider로 순환 주입을 피한다.
- LISTEN 성공 즉시 backoff 초기화하지 않고 연결이 30초 이상 유지된 경우만 초기화한다. 실패 사이 0.5/1/2/4/8/10초(최대 10초), 행사 비활성 구간은 기존 0.5초 대기. 이 수치는 설계 선택이며 실제 장애 복구/부하 실측은 Infra #32에서 확인한다. 기존 전용 연결·writer·keepalive·fallback 유지.
- 단위 backoff/유효 Push 설정/선택 provider no-op 및 예외 격리, 격리 PG 기존 presence 검증에 OFF 시 신호 없음/ON 복구 검증 추가. 신규 CI 결과는 PR에서 별도 기록. 실제 DEV/PRD 설정·배포·활성화·300명 부하 미수행. 코드 기본 OFF/승인 게이트 및 이미 검증한 #224 main Hotfix는 그대로 유지한다.
