# #205 발표 운영자 콘솔 · 내부 API 구현 후보

## 사용 범위와 남은 선행 작업

팀이 사용하는 PC 운영 콘솔(FE #212)에서 전체 DB 등록·관측 접속 집계와 검증된 활성 모의 가입 고객 및 승인 배정 고객의 상세 상태를 조회하고 승인된 합성 고객만 개별/선택/전체 모의 급여를 입금한다. 실제 송금, 전체 DB 초기화, 학생 익명 방송은 범위 밖(#67/#206). 신규 DB 테이블/컬럼·의존성 없음.

현행 #132 승인 manifest는 P02 2026-12-07~10, P03 12-07의 입금 전 원천을 보유한다. #208의 운영자 전용 [PRE_CREDIT 준비 모드](../seed/v2.1/demo-date/DEMO_ACCOUNT_BATCH.md)는 검산된 P02만 새 독립 D194 계정 6개로 복제하는 후보이며 일반 가입/기존 rolling 고객은 보존한다. 관리자 승인 배정(D194 예약 ID, 실제 owner/login 및 P02)에서는 기존 manifest의 계좌·이전 급여·신규 급여 참조를 각각 SG<owner>-로 결정적으로 분리하고 나머지 금액·회사·시각·원천 scope를 유지한다. 기존 고정 고객 및 기관 경로는 그대로. 실제 KST 업무일, 활성 계정, 승인 배정·현재 동의/조회·최초 설정, 급여일/회사/잔액/거래 참조, 입금 전 회차/선택 상한을 기존 엔진이 재검증한다. 이미 입금된 표준 rolling 고객 또는 미승인 날짜·시나리오는 기존 자료를 수정하거나 지급하지 않고 제외/검산 거절한다. 새 자료 생성/격리 검증/운영 승인 및 실제 6계정 배정은 아직 미수행.

## 관리자 인증 · 승인 전 OFF

- 일반 고객 JWT/쿠키, 기관 토큰, QR/PC 코드와 다른 256비트 운영자 Bearer. 운영 PC에서 수동 입력해 메모리에서만 사용, 새로고침/종료 때 제거. 브라우저 저장소/URL/FE 번들/로그/분석 도구/공유 자료에 저장하지 않음. 현재 팀 공용 행사 자격으로 개인별 관리자 인증/감사 주체 구분은 지원하지 않는다.
- 서버에서 행사 시간/명시 승인/키 형식·중복/정확한 승인 HTTPS Origin/HTTPS 요청/명시 헤더 및 Fetch Metadata/별도 역할을 검사. GET은 Origin 생략 가능, POST는 정확한 Origin 필수. 고객 JWT 또는 쿠키만으로는 접근 불가. Admin role은 네 경로에만 허용, 일반 고객·기관 경로는 접근 불가. 모든 응답 no-store.
- WAS는 request.isSecure()가 true인 경우만 허용. 실제 TLS 종료 Gateway에서 신뢰할 수 있는 HTTPS 표시/forwarded header 처리 및 직접 WAS 우회 차단을 루비님과 반드시 검증한다. 임의 X-Forwarded-Proto 값을 신뢰하도록 변경하지 않는다. infra #30에서 TLS 종료 Gateway의 실제 접속 IP만 정확히 허용하는 Tomcat RemoteIpValve를 구성·검증한다. 후보 설정은 server.forward-headers-strategy=native, server.tomcat.remoteip.protocol-header=X-Forwarded-Proto, server.tomcat.remoteip.remote-ip-header=X-Forwarded-For, server.tomcat.remoteip.internal-proxies=승인 Gateway IP만 일치하는 정규식(기본 광범위 사설망 패턴/와일드카드 금지). Gateway가 외부 전달 헤더를 제거하고 자체 값을 설정하며 직접 WAS 접근을 네트워크에서 차단한다. 신뢰 Gateway 경유 HTTPS는 200, 외부/직접 위조 헤더·비HTTPS는 차단을 두 WAS에서 입증하기 전 관리자 OFF. 실제 Gateway IP/설정은 이 PR에서 확정 또는 변경하지 않는다. Gateway의 관리자 경로 접근/IP·전체 시도 제한/본문 크기/타임아웃/헤더 중복/로그 필터와 2 WAS 설정 일치 승인 전 OFF. 현재 인증 성공 요청의 단일 WAS 고정 1분창 GET 120/나머지 20회 상한은 추가 보호이며 무인증·전역 제한을 대신하지 않는다.
- 운영자 자격과 서명키는 각각 별도 CSPRNG 32바이트의 unpadded base64url. 기존 JWT, 기관 키, 초대 키와 중복 금지. 행사 종료 또는 자격 유출 시 OFF/키 교체/확인권 폐기. 실제 DB archive 복원 전에도 OFF 및 행사 키 회전; 이전 확인권 재사용 금지.

| 환경변수 | 의미 |
| --- | --- |
| APP_ADMIN_ENABLED | 기본 false |
| APP_ADMIN_ACCESS_CONTROLS_APPROVED | 기본 false; 실제 승인된 운영 환경 |
| APP_ADMIN_TOKEN | 운영자 256비트 비공개 자격 |
| APP_ADMIN_TICKET_KEY | 독립 256비트 미리보기 서명 키 |
| APP_ADMIN_ORIGIN | 실제 승인 HTTPS origin, 경로/끝 슬래시 없음 |
| APP_ADMIN_STARTS_AT / ENDS_AT | ISO Instant, 최대 24시간 |
| APP_ADMIN_TARGETS | 내부 owner:loginId:role:persona 쉼표 구분, 최대 50개; 역할 JUDGE/PRESENTER/RESERVE/MEMBER, P01~P05. 실제 승인된 합성 계정 배정표만 사용 |
| APP_PAYDAY_DEMO_DEPOSIT_ENABLED | 기존 승인된 입금 전 자료에 대해 별도로 true 필요 |
| APP_PUSH_IN_APP_ENABLED | 기본 false, 승인 후 명시 true로 앱 내부 알림/접속 관측 활성화 |
| APP_PUSH_IN_APP_NOT_BEFORE | 선택적 앱 전용 시작 기준, 없으면 기존 유효 OS cutoff 또는 신규성 창 |
| APP_PUSH_ENABLED 및 기존 키 | OS Web Push에만 필요, 기본 false, 실제 기기 권한·운영 승인 후 활성화 |

실제 키/배정값은 승인된 런타임 주입만 사용. 팀의 실제 운영 배정과 원천 승인, TLS, Gateway, 배포 후보 커밋의 최신 ERD/DB 구조 및 300명 부하 검증이 끝나기 전 설정을 변경하지 않는다. 실제 DB 배정/활성화 미수행.

## API

공통 prefix /api/v1/internal/admin. 기존 공통 envelope {success,data,error}. Authorization: Bearer (운영자 자격), X-Payday-Admin: 1; 쓰기 POST에서 승인 Origin 필수. [별도 OpenAPI](admin-openapi.yaml)는 내부 검토·FE 연동용이며 공개 Swagger에 등록하지 않는다.

| Method/path | 의미 |
| --- | --- |
| GET /session | 관리자 인증/행사 만료 epoch seconds |
| GET /users?size=30&cursor=user_N | 활성 모의 가입/승인 고객 상세 keyset 페이지(1~50), 전체 등록·관측 접속 집계, 다음 고객 cursor |
| POST /payroll/preview | scope ALL/SELECTED, userIds 배열. ALL은 빈 배열·전체 승인 배정(100명 초과 시 409, 확인권 없음); SELECTED는 1~100 고유 user_N만 승인 조회. 고객별 사유/금액, READY만 서명 확인권 |
| POST /payroll/confirm | ticket만 허용. 서버가 동일 대상·업무일·승인 배정·원천·금액·만료를 재검증하고 고객별 결과 반환 |

GET 사용자 조회의 registeredUsers/onlineUsers는 전체 DB 집계다. 상세는 활성 hash 및 승인 owner/login 일치 또는 소유 모의 원천 검증을 통과한 고객만 포함한다. 모의 가입 증빙은 서버 발급 SG<owner>-P0x-B001(기존 활성 PAYDAY/PAYDAY02~05는 해당 P0x-B001)과 동일 고객의 MOCK_MYDATA BANK-001 페르소나 scope 일치이며 모호한 원천은 제외한다. 이름·접두사만으로 노출하지 않으며 원천 없는 미승인 고객은 집계에만 포함한다. nextCursor는 마지막 상세 행에서 생성하며 페이지 크기 1~50, 조회 총수와 급여 배치 상한은 별개다. 표시값은 기존 로그인 ID/가명 ID 및 상태만 사용(실명·이메일·계좌·해시 제외). 승인 배정 역할이 우선하며 미배정 모의 가입자는 MEMBER, STU 예약 ID와 소유 P01 증빙을 갖춘 경우 STUDENT로 표시한다. 학생 표시는 행사 지급 승인이나 실AI 사용 권한을 부여하지 않는다. 미승인 고객의 급여 상태는 NO_APPROVED_SOURCE, 금액 null, 알림 상태 NOT_APPLICABLE이다. 지급 preview/confirm은 별도 승인 및 고객별 검산을 유지한다. SELECTED/확인권은 최대 100명, ALL 승인 후보가 100명을 넘으면 ADMIN_BATCH_LIMIT(409)로 거절하고 일부를 지급하지 않는다. 계정 활성 여부와 최초 설정 완료 증빙은 별개. setupEvidence=NOT_RECORDED/RECORDED_COMPLETE/RECORDED_INCOMPLETE/UNKNOWN: 최신 완료 증빙일 뿐 현재 금융 검산을 대신하지 않는다. CHECK_REQUIRED는 당일 승인 원천 후보이지 지급 가능 확정 아님, PAID_RECORDED는 당일 급여 원장/매칭 증빙 존재. 정확한 READY는 미리보기에서 확인. 앱 heartbeat 기준 presence=ONLINE(활성 탭·15초 이내)/RECENT(60초 이내)/OFFLINE(기록 있음·60초 초과)/UNKNOWN(관측 없음 또는 기능 OFF). 5초 갱신은 FE에서 수행하고 접속수는 고객별 중복 제거; 앱 비활성/강제 종료/네트워크 단절/로그아웃 지연으로 실제 사람 수나 즉시 상태 보장 아님. devicePushRegistered는 저장된 유효기간 내 구독 기록이지 실제 OS 표시 권한 확인이 아님. 목록과 카운트는 짧은 조회의 관측치이며 하나의 불변 스냅샷으로 간주하지 않는다.

미리보기는 기존 입금 엔진과 동일한 사전 조건·고객 잠금으로 확인하되 금융 쓰기 없음. HMAC 서명 확인권에 랜덤 operationId, KST 날짜, 준비된 owner/login/role/persona/원천 참조/금액, 만료(최대 120초)가 포함된다. 확인권은 기밀 암호화가 아닌 변조 방지, 메모리만 사용. 프론트가 금액·계좌·날짜를 지정하지 않는다. 확인 시 선택 범위/원천 재검산; 동시 요청은 기존 고객 잠금·원장/급여 이벤트 고유 참조로 중복 지급 방지. 고객별 독립 트랜잭션으로 성공/실패 분리; 한 고객 실패로 이미 커밋된 타 고객을 취소하지 않는다. 결과 PAID, ALREADY_PAID, BLOCKED, UNKNOWN. 동일 확인권 재시도는 지급 영수증의 동일 참조를 재검증하며 전체 응답 바이트 동일성은 보장하지 않는다. 만료/상태 변경 시 다시 조회하고 재미리보기. UNKNOWN은 커밋 결과가 불명일 수 있으므로 자동 재전송/임의 재입금 금지. 저장된 기존 원장/이벤트 증빙과 운영 로그(operationId, 가명 user, 결과/사유)로 확인. 영속 별도 배치 요청/감사 테이블·개별 운영자 ID는 이번 범위에 없음.

급여 수신 동의는 입금 가능 여부와 독립. 미동의 고객도 정상 모의 입금은 수행, 알림 이벤트는 기존 PayrollEventService 정책을 따른다. notificationStatus=NOT_OPTED_IN/NOT_CREATED/PENDING/APP_ACKNOWLEDGED/OS_PROVIDER_ACCEPTED/FAILED_OR_UNKNOWN/SUPPRESSED/EXPIRED_UNCONFIRMED/UNKNOWN/NOT_APPLICABLE. 앱 ACK는 FE 화면 표시 후 ACK 기준, OS 공급자 수락은 실제 OS 표시 보장 아님. 지급 결과/사용자 조회에서 각 상태를 구분. 일반 공지 및 학생 Mock 신호는 #206 별도.

## 검증

- 단위: 관리자 자격·다른 자격 분리, HTTPS/Origin/헤더, 승인/기간/중복 설정, 서명 변조 및 로컬 요청 상한.
- 기존 pre-credit PostgreSQL HTTP 회귀에 관리자 인증/페이지/권한/미준비 차단/미리보기 불변·금액 대조/변조 거절/확인 지급 및 재시도 추가. 기존 기관 경로/실패 롤백/독립 검산/다른 고객 불변 유지.
- JPA PostgreSQL 알림 테스트: OS 키 없어도 앱 heartbeat·수신·ACK, 미동의 고객 접속 관측만, OS claim 없음. 기존 9건에 1건 추가 및 CI skip 방지 카운트 갱신.
- 실제 로컬 Gradle/CI, 두 WAS 동시 관리자 확인·실환경 HTTPS/부하, 관리 FE/심사위원 모드 알림 및 OS 실기기, 실제 #194 입금 전 원천 검산 및 DEV 실행은 별도 검증. 실제 데이터/환경 설정 변경 없음.

### 리뷰 후속 활성화 조건

- 기본 OFF에서 앱 heartbeat/접속 관측은 중지되며 OS도 OFF이면 PushScheduler 작업을 등록하지 않는다. 발표용 앱 알림을 쓰려면 두 WAS에서 APP_PUSH_IN_APP_ENABLED=true를 명시 승인한다. 기존 OS Web Push를 ON으로 사용하는 환경에서도 기존 앱 활성/ACK 동작을 보존하려면 앱 스위치를 별도로 true로 설정·검증해야 한다. 고객 수신 동의는 이 서버 운영 스위치와 별개이고 기존 급여 입금·배너는 변경하지 않는다.
- enabled=true/승인 누락은 `PAYDAY_ADMIN_APPROVAL_REQUIRED_DISABLED`, 파싱/중복/형식 오류는 `PAYDAY_ADMIN_CONFIG_INVALID_DISABLED` 고정 WARN만 출력하고 관리자 OFF. 정상 OFF 경고 없음. 다른 인증의 기동을 차단하지 않으며 값/예외 원문 미기록.
- rolling-postgres의 12/09·10 각 날짜를 강제 재실행하고 해당 날짜 성공 marker와 XML의 skip/failure/error 없음 모두 확인. 합성 CI 검증과 운영 승인·자료 실행은 구분.


## 학생 P01 월급 입금 전 시연 후보 (12/09)

- 별도 날짜별 P01 원천은 12/07~10 KST 06:00 기준. 기존 표준 P01과 달리 당일 급여 320만원, 급여 이후 성과급 10만원, 제외 지출 10만원을 아직 발생하지 않은 거래로 보류한다. 입금 전 잔액/출금 가능액 25만원, 이전 급여 3건, BANK-004 36건. 지급 후 잔액 345만원, 원천 37건, 선택 가능 원금 320만원(표준 기입금 P01의 310만원과 구분). 기존 고객과 기존 원천을 수정하지 않는다.
- `node scripts/prepare_demo_precredit_catalog.mjs 2026-12-09 NEW_DIRECTORY --student-p01`로 검토 catalog 및 digest 생성. 자동 승인 금지. 격리 검증·팀 승인된 정확한 파일/해시만 읽는다. APP_SIGNUP_STUDENT_PRE_CREDIT_ENABLED=false 기본 OFF; ON 시 APP_SIGNUP_STUDENT_PRE_CREDIT_FILE/DIGEST/DATE가 동일 당일 승인 자료여야 한다. 잘못되거나 누락되면 학생 가입 503, 표준 P01/rolling으로 우회하지 않는다. 일반 가입 설정/랜덤은 보존. 기존 가입 접근/정원/동시성 제한 필수.
- 학생별 원천 복제 트랜잭션 안에서 입금 전 잔액·이전 급여·당일 거래 없음·원천 증빙·초기 설정을 재검증, 불일치 롤백. 기존 기관 지급 API에 학생 원천을 노출하지 않는다.
- APP_ADMIN_STUDENT_TARGETS_ENABLED=false 기본 OFF. 승인된 행사 시간에 생성된 활성 STU, 소유 P01 원천 및 해당 날짜의 입금 전 합성 약정 증빙만 관리자 지급 승인 후보에 추가(일반 모의 가입의 읽기 전용 조회는 별도). 고정 승인 계정과 함께 ALL 후보가 100명을 넘으면 ADMIN_BATCH_LIMIT(409), 일부만 전체 지급하지 않음. 개인/SELECTED 및 확인권은 요청 대상만 재검증하며 총 승인 인원과 무관하게 최대 100명. 행사별 영구 등록 식별·더 큰 배치 정책은 별도. 미승인 모의 가입 고객도 읽기 전용 목록에는 표시하며 지급 승인은 부여하지 않는다.
- 기존 고객별 검산·설정 완료·정확한 급여일/회사/계좌·동의 및 원장 멱등 지급 경로 유지. 학생은 최초 설정에서 P01 급여일을 해당 시연일로 지정해야 한다. 실제 CI/DEV, FE, 동시 지급·부하, 가입/자료/운영 승인 및 공개 QR 검증 전 ON 금지.

## 12/09 공통 심사위원 QR 현황판 계약

- 발표 자료의 공통 QR 1개(/judge/)로 예상 심사위원 4명이 각 브라우저에서 독립 계정을 발급받는다. 기존 #213 prepare/enter 및 유효 복구 쿠키 재사용. 모바일/PC 별도 브라우저·쿠키 삭제는 별개 계정일 수 있고, 공개 QR은 실제 심사위원 신원 확인 수단이 아니다. 접속 자격·행사 시간·발급 상한·AI 예산은 기존 별도 승인 유지(이번 변경은 값/권한을 변경하지 않음).
- /users 첫 페이지의 judgeEvent(활성·승인 행사이며 양쪽 실제 유한 시작/종료가 설정된 경우): 발급 한도 계산과 동일한 예약 J9 ID 및 행사 생성 시간 범위의 등록 기록 수, 현재 설정 한도, 행사 기간. OFF/기간 외/설정 오류/한쪽 또는 양쪽 미설정/1970·9999 열린 범위/후속 페이지는 null. 사용자가 목표 4명으로 정했더라도 서버 발급 한도 설정을 임의로 4로 변경하지 않는다. 등록 기록과 확인된 상세가 다르면 미확인 상세로 구분한다.
- 활성 행의 소유 모의 원천·BANK-001 증빙, 서버 예약 ID, 행사 생성 시간, 자동 별칭 형식을 모두 만족하면 role=JUDGE, displayName=자동 별칭, judge={registeredAt,analysisStatus,confirmedPlan}. 등록 시각은 최초 성공 DB 가입 시각이며 첫 QR 스캔 시각이 아니다. 기존 승인 JUDGE 계정과 구별한다. 이름 원문/자격/해시/계좌/AI 원문 미반환. 현재 시간 범위는 기존 발급 및 세션 정책과 동일한 추정 범위이며 별도 영구 행사 증빙은 아님. 행사 중 DB 삭제/복원/기간 변경 금지.
- 최근 analysis_session의 행사 범위 저장 상태(만료 구분), allocation_plan 확정 시각 증빙 존재만 조회. AI 실제 사용량/토큰/비용은 별도 공유 장부 조회 계약이 필요. 표시 분류가 지급·실AI·초기화 승인에 영향을 주지 않는다. 기존 승인 원천 없으면 NO_APPROVED_SOURCE 유지. 신규 스키마/환경 설정/엔드포인트/의존성 없음. 4명 독립 발급/재접속/5번째 거절/상세 분류/미승인 지급 차단은 격리 rolling PostgreSQL 회귀에 추가. 실제 CI·DEV/부하·4기기 검증은 별도.

## 12/09 c58fb82 리뷰 후속 · 확정 조회 정책과 활성화 게이트

- #207의 과거 정책(비승인 고객은 집계만)에서 #210/#283으로 조회 범위를 확장한 것은 12/09 사용자 요구(일반/학생을 포함한 모든 검증된 모의 DB 가입자 운영 확인)에 따른 의도적인 변경이다. 현재 계약은 전체 DB 집계와 활성 승인 배정 또는 소유 모의 원천/BANK-001 검증 상세로 구분한다. 미검증/비활성/실제 고객 상세는 제공하지 않는다. 표시 필드는 로그인 ID 또는 공통 QR 자동 별칭, 가명 user_N, 서버 역할·시나리오, 접속 관측, 설정·알림 동의 및 승인 지급 상태에 한정. 로그인 ID도 사용자가 입력할 수 있는 식별자이므로 공개 발표·스크린샷에 노출하지 않고 개인 정보가 없는 모의 값만 사용한다. 관리자 승인 HTTPS 경계 유지. 실제 운영 활성화 전 팀의 조회 범위/식별정보 최소화 합의 확인 필요(#205). 예전 문서와 달리 미승인 모의 계정의 상세는 지급/AI/초기화 권한을 부여하지 않는다.
- #207의 승인 6명만 반환하던 격리 회귀를 변경 계약에 맞게 갱신. 모든 keyset 페이지에서 승인 6명 포함, 중복/역순 없음 및 추가 행의 모의 원천·MEMBER/STUDENT·NO_APPROVED_SOURCE/null 금액/NOT_APPLICABLE을 검사하며 기존 6명 중 4명 실제 지급, 원장/동의/멱등 검증 유지. 학생 테스트도 승인 대상과 읽기 전용 행을 구분한다.
- SELECTED와 confirm은 요청 owner만 승인 조회(행사 시간·STU·해시·SG P01·당일 합성 약정/고정 매핑 충돌 검증 보존). ALL만 51행까지 확인 후 전체 승인 후보 50명 초과시 409 ADMIN_BATCH_LIMIT. 일부 대상의 확인권을 발급하지 않고 실제 지급하지 않는다. 기존 ticket 최대 50명 및 대상별 재검증 유지. 격리 P01 복제로 51명 승인 후보에서 ALL 거절·기존 ticket 멱등·개인 지급 성공 회귀 추가. 대량 전체 지급 또는 임의 상한 확대는 하지 않는다.
- 심사위원 analysis_session/confirmed_plan은 확인된 해당 페이지의 QR 계정만 한 SQL로 조회(기존 행별 2회 제거). 미승인 MEMBER의 지급 원천/기록/알림 행별 조회 생략 유지. mock/verified lateral 및 활성 학생 승인 목록 비용은 남아 있다.
- **운영 활성화 전 필수:** 승인된 격리 PostgreSQL 17/동일 스키마·두 WAS/Gateway에서 실제 복제된 모의 가입자 300명(일반·학생 혼합, 예상 심사위원 4명 포함)과 heartbeat를 구성. 50행 keyset 6페이지 이상 전부 조회, 기본 5초/페이지 수 조정 주기에서 관리자 1명 및 동시 관리자 2명, 신규 가입/접속 변화와 승인 지급 동시 수행. 워밍업 후 최소 10분, 페이지별·전체 순회 p50/p95/p99/max 응답 시간, SQL 수·EXPLAIN(ANALYZE, BUFFERS)·DB CPU/연결/lock wait, 429/5xx/timeout, 누락·중복·승인/원장 불변을 기록. 기준은 FE 20초 요청 제한 이내 및 한도·운영자가 합의한 갱신 지연 SLO를 충족하고 지속 오류/부하 증가가 없는 것. 결과·SLO/두 WAS 접근 제한·팀 승인 기록 전 관리자/학생 공개 운영 OFF 유지. 현재 측정 미수행; 단위 및 격리 CI 성공은 실부하 승인 아님.
- FE 계약 정적 대조: #249 학생 가입 및 중복 확인에서 X-Payday-Student: 1 + X-Payday-Browser: 1, 기존 Cookie LoginData 및 STU 규칙. #283(병합) STUDENT/MEMBER role 및 50행 keyset, 선택 지급 50명. #285 judgeEvent(첫 페이지 optional/null), judge(행 optional/null), 상태 enum, JUDGE 자동 별칭·P01~P05, 날짜/이벤트 검증. 실제 4브라우저/DEV 및 화면 검증은 별도. 409 상한 오류는 관리자 인증 만료/503과 구분하여 FE에서 선택 지급 안내.

## 12/09 #217 최신 develop 정합

- 기기별 복구/JWT 4시간 정책과 선택 시작·종료 설정을 보존한다. 관리자 adminWindow는 QR 인증의 기본 열린 범위(1970~9999)를 현재 행사 증빙으로 사용하지 않는다. 양쪽 유한 시작/종료가 명시되고 현재 승인·활성인 경우만 행사 집계/상세를 제공한다. 하나라도 빠지거나 열린 경계, 기간 외, OFF/설정 오류이면 judgeEvent=null 및 모든 행 judge=null. 가입·세션·실AI/지급 권한, 기존 고정 배정 역할, 일반 검증 모의 상세는 그대로. 관리자 현황판을 사용하는 발표는 구체적 시간 설정 필요(4시간보다 길 수 있음). 기존 J9 전체 발급 한도와 현재 행사 집계가 같다고 단정하지 않는다.
- CodeRabbit의 STU 예약 범위 지적: #210 적용 전에도 일반 가입에서 STU ID가 가능했던 이력이 있어, 학생 기능 OFF만으로 기존 STU 고객의 분석 접근을 보존한다고 주장할 수 없다. **develop 머지/자동 배포 전에** 승인된 읽기 전용 DB 사전 점검으로 기존 STU 예약 범위 계정 유무·소유 P01 증빙·일반/학생 구분을 팀과 검토하고 충돌 해소 결정 기록이 필요하다. 미확인 시 배포 보류. 실제 운영 DB 조회/수정 없음. 분류 장애는 유료 모델 차단을 유지하고 복구·재시도/예산 장부의 분류 실패 영향은 별도 팀 확인. 이전 전체 인원 50명 초과 confirm 중단 지적은 2092594의 owner별 승인 조회로 보완했으나 최신 리뷰 결과 확인 필요.

## 12/10 공통 심사위원 QR의 동적 지급 승인 후보 (#205/#208)

- Git에 승인된 당일 심사위원 입금 전 pack이 등록되고 기존 심사위원·관리자 승인 및 유한한 행사 시간 경계가 모두 유효할 때만 J9 신규 고객을 동적 지급 후보에 포함한다. pack이 존재하면(불완전/미승인/손상 포함) 고정 APP_ADMIN_TARGETS 수동 등록으로 J9를 우회 승인하지 않는다. pack이 전혀 없을 때만 main 기존 고정 매핑 및 기존 비-SG 원천을 그대로 유지하며 신규 J9 SG 지급 경로는 허용하지 않는다. 현재 행사와 관리자 승인 시간의 교집합 및 당일 KST 생성, 서버 예약 J9/자동 별칭/활성 hash, 소유 SG 계좌, 일치한 MOCK_MYDATA BANK-001 scope 및 당일 PRECREDIT 대출 또는 저축 모의 약정 증빙을 모두 검증한다. 표준 rolling J9와 다른 날짜/행사 고객은 미승인 유지.
- 승인 자료에서 실제 배정된 P01~P04의 고유 SG 급여 원천만 해석하며 SELECTED/ALL/confirm에서 동일 기준과 기존 고객별 preview/원장·설정·동의·멱등 검산을 그대로 적용한다. 기존 50명 상한 및 기관 원천 경계는 변경하지 않는다. QR 자체가 실제 심사위원 신원 인증 또는 관리자 권한을 뜻하지 않는다.
- [가입 및 승인 pack 절차](SIGNUP_IMPLEMENTATION.md). 이번 구현만으로 운영 승인, 파일 등록, 배포 또는 지급이 발생하지 않는다. **코드와 당일 승인 pack을 #227 동일 PR에 반영하고 같은 이미지 SHA로 배포**해야 한다. 실제 이전 J9 고정 매핑 의존 여부는 PRD 읽기 전용 점검 필요. 운영 신규 QR은 승인 pack+최종 CI+행사 초기 빈 4자리 확인 후 공개한다. 행사 종료 후 권한 종료 및 pack 제거/새 날짜 pack 배포 필요. DB 스키마·신규 환경변수·Gateway 변경 없음.
- 동적 J9의 미리보기/지급은 행사·관리자 승인·확인권 종료 중 해당되는 가장 이른 시각을 전달하며 고객 잠금 획득 후, 검산 완료 및 첫 금융 쓰기 직전 재확인한다. 종료 경계에서는 신규 쓰기를 차단하고 행사 내 정상 지급과 멱등 재시도는 보존한다. 학생·기존 고정 지급은 기존 계약 그대로 유지한다.

## 12/10 80명 발표 접속 대응 — 월급 지급 배치 100명 (#205)
- ALL 승인 후보 합계 100명, SELECTED 고유 고객 1~100명, 확인권/결과 100명으로 확대. 학생·심사위원·기존 고정 승인 후보 합계에 적용. ALL은 101행까지 검사해 100명 초과 시 409 및 부분 지급/확인권 금지. 101명 SELECTED는 400. 고객별 원천, 최초 설정, 행사, 멱등성, 기존 120초 확인권 및 독립 지급 트랜잭션 유지. 승인 후보가 곧 READY는 아니다.
- 확인권 최대 48,000 ASCII 문자(100개 최장 허용 대상/서명 포함)로 발급·수신 상한을 일치시키고 초과 발급 차단. GET 사용자 페이지당 50명, 수동 APP_ADMIN_TARGETS 최대 50개, 심사위원 정원, 초기화 한도·가입 한도는 변경하지 않는다. FE 지급 선택/결과 파서 및 타임아웃 동시 정합 필요. 이전 50명 배치 기록은 당시 정책이다.
- 12/09·10 격리 회귀에서 실제 P01 100명 승인 후보의 ALL/SELECTED 수용, 101명 ALL/SELECTED 차단, 기존 확인권/개별 지급 보존. 12/10에는 80명 온보딩 완료 후 ALL preview 및 confirm 실제 지급/원장 멱등성 검증, 월급 배치 지연을 기록한다. 실제 PRD/Gateway 타임아웃, 두 WAS 동시 사용자 부하 및 80명 실제 알림은 별도 검증. 운영 중 결과 유실 시 자동 confirm 재전송 금지.

- #233의 a2bda06 rolling-postgres: 12/09 학생/심사위원 회귀 성공, 12/10 대량 온보딩/지급 중 테스트 JVM heap OOM으로 실패. 동일 100/101 후보 경계, 80개 실제 설정·지급·멱등 회귀를 유지하면서 해당 테스트만 JDBC clock 대체용 실제 JdbcTemplate(호출 이력 미보관)으로 교체하고 Gradle 테스트 worker heap 2GiB를 부여한다. 운영 WAS/DB/승인/지급 한도는 변경하지 않는다. 재실행 결과 및 실제 PRD 성능은 별도 확인한다.

### #233 배포 전환 및 대량 지급 확인

- #227·#232·#234와 #231의 최신 main을 보존한다. FE #319는 main 병합(da5dd61)되었으나 운영 배포 확인과 별개다. 상한 50인 구 WAS와 100인 신 WAS의 혼합 버전에서는 51~100명 확인권이 다른 WAS에서 거절될 수 있다. **배포/롤백 시작 전에 관리자 payroll preview/confirm 양 경로의 신규 접근을 승인된 기존 운영 절차로 중지**하고 진행 중 confirm이 모두 끝났는지 결과/원장 대조 후 전환한다. 발행 확인권의 최대 120초 만료를 확인하고, 두 WAS 동일 digest/설정과 FE 호환·Gateway 요청/응답 크기 및 timeout을 확인한 후 재개한다. 기존 관리자 전체 OFF를 사용하면 현황판도 중단될 수 있다. 이번 PR은 Gateway나 새 환경변수로 강제 전환하지 않으므로 실제 전환 통제는 별도 승인·실행 필수.
- 기존 50명 배치 이력은 당시 정책이며 #233의 100명은 승인 후보/선택/확인권/결과 상한만 변경한다. ALL 101명 이상이면 확인권 없이 409, SELECTED는 100명씩 별도로 승인한다. 고정 배정 50개, 조회 50행, 초기화 제한 및 학생/심사위원 원천·행사 승인 경계 불변.
- 이전 1ce3f9a 격리 CI에서 80명 ALL preview 10989ms / confirm 29625ms 확인. 합친 최신 테스트는 해당 80명 실제 지급·재시도 회귀와 별개로 #232의 자동 입장 82명 및 기존 미지급 18명을 합쳐 100명 SELECTED READY/실제 지급/동일 확인권 재실행(ALREADY_PAID)/고객별 단일 원장 및 잔액 검증. 자동 발급의 DB wall clock 생성 시각은 기존 가입 fixture와 동일하게 격리 행사 시각에만 맞춘다. 고정 테스트 시계에서 측정한 시간이며 실제 120초 만료 경계·두 WAS/알림/Gateway의 응답 성공을 보장하지 않는다.
- 고객별 독립 트랜잭션은 유지한다. 대량 지급은 단일 원자적 100명 동시 입금이 아니며 중간 만료/실패 시 이미 커밋한 급여는 보존하고 후속 결과는 BLOCKED/UNKNOWN으로 구분한다. 운영에서는 120초 확인권 및 FE 요청 제한과 실제 Gateway/ALB 제한을 모두 검증한다. 응답 유실·UNKNOWN·롤백 전환 시 자동 재전송하지 않고 원장/급여 이벤트를 대조 후 미지급 대상만 새 preview/confirm으로 승인한다.
