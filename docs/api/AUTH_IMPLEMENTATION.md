# #15 인증 구현 및 검증 가이드

기준: [API-28/01 OpenAPI](openapi.yaml), [API 규칙](API_RULES.md), [시연 운영안](../seed/v2.1/DEMO_SETUP.md), [#15](https://github.com/won-payday/backend/issues/15), #16/#18/#67/#70. 기존 users/finance_connection만 사용한다. #15 신규 DB의 users.login_id CHECK를 대문자·숫자로 강화하며 테이블/컬럼 추가 없음.

## 구현 범위

- POST /api/v1/auth/login: ID 대문자 영문·숫자 1~10자(소문자 등 형식 오류 400), 비밀번호 1~128자 입력 형식. 미등록 ID, 비활성 sentinel, 불일치, 지원하지 않는 해시/BCrypt 72 UTF-8 바이트 초과는 동일 401 INVALID_CREDENTIALS. raw BCrypt cost 12 고정, 미등록/비활성에도 cost 12 더미 해시 검증. 이메일·가입·갱신 API는 제외.
- 성공 응답은 기존 LoginData(accessToken, tokenType=Bearer, expiresIn=3600, user.id=문자열, user.name). user.id는 user_ 접두어의 문자열로 프론트는 파싱하거나 권한 판단에 사용하지 않는다. 고객의 실제 내부 ID는 서명된 JWT sub로만 인증 주체에 전달한다.
- 기존 환경변수 JWT_SECRET(승인된 무작위 32바이트 이상, 비밀관리 경로)만 사용한다. 설정 없음/짧음은 기본 빈 설정이 허용되는 로컬/DEV에서 로그인 503, 보호 API 인증 실패. prod 프로필은 JWT_SECRET 자체가 필수 설정이며 미주입 시 기동 실패할 수 있다. 기존 의존성 범위에서 JDK HMAC-SHA256 및 Jackson 엄격 파싱으로 서비스 자체가 발행한 고정 HS256 JWT만 허용한다. issuer/audience, 양수 sub, iat/exp, jti 및 서명 검증, 1시간 만료, 보호 요청마다 현재 raw BCrypt 해시의 키 기반 인증 지문 비교로 해시 교체/비활성화 이전 토큰을 거절한다. 해시/토큰/비밀번호 로그 금지. 비밀번호를 환경변수 기본값으로 두지 않는다.
- 기관 전용 API-12는 별도 기관 인증 구현 전 denyAll. Swagger 및 기존 health/prometheus 공개 경로 유지, 고객 보호 API는 검증된 CustomerPrincipal.userId만 사용한다. 실행 Swagger에는 bearerAuth를 등록하고 entry에 인증 요구를 표시한다. 401/403도 공통 JSON 응답, WWW-Authenticate: Bearer(401).
- GET /api/v1/entry: (12/02) 인트로는 프론트가 항상 표시하므로 `INTRO`는 반환하지 않는다. 유효 동의/연결 세 기관 미충족 → CONNECT, 모두 유효 → SETTINGS, completed=false. #60 원천 코드 0010001/MOCK:WOORI_CARD/MOCK:SECURITIES 사용. 약관/범위 실제 코드 및 최신 조회 그룹 완료 증빙은 #16, 급여·생활비/정기지출 완료 증빙은 #18/#16/API-11에서 연결한다. INTRO/DASHBOARD는 확인 가능한 상태 기준이 아직 없으므로 #15에서 추정하지 않는다. 분석 가능 여부 또한 entry 응답만으로 허용하지 않는다.

## 다중 WAS의 시계 오차

[인프라 설계](https://github.com/won-payday/infra/blob/develop/docs/infrastructure.md)는 DEV 단일 LXC, PRD 서울 리전 2a/2c의 WEB·WAS Active-Active 구성을 기준으로 한다. PRD는 아직 구축 예정이므로 실제 운영 환경은 배포 후 검증한다. 단일 WAS에서도 시스템 시각 조정이 발생할 수 있으며, 다중 WAS에서는 발급 서버와 검증 서버의 시계 차이로 정상 JWT가 거절될 수 있다.

- 발급 시각(iat)이 검증 WAS의 현재 epoch 초보다 최대 30초 미래이면 허용하고 31초 이상이면 거절한다. 고정 정책이며 환경별 임의 설정이나 별도 환경변수는 추가하지 않는다.
- 만료 시각(exp)은 발급 시각 + 3600초로 고정한다. 검증 WAS의 현재 시각이 exp 이상이면 즉시 거절하며 만료 유예를 추가하지 않는다. 발급 응답 expiresIn, 서명/클레임/현재 계정 검증은 그대로 유지한다.
- 실제 WAS 간 시계 차이는 여전히 존재할 수 있으므로 Infra가 시간 동기화 및 시계 오차를 확인해야 한다. 30초 허용은 정상 토큰의 불필요한 거절을 줄이는 장치이지 시간 동기화를 대신하지 않는다.
- 고정 Clock을 가진 두 JWT 서비스로 발급/검증을 재현하여 1초·30초 미래 발급 허용, 31초 미래 발급 거절, 만료 직전 허용 및 만료 시각/이후 거절을 검사한다. 실제 PRD 다중 WAS 검증은 별도이다.

## 로컬/CI

1. 승인된 격리 PostgreSQL 17 payday_seed_review에 #13 스키마/제약/Seed를 적용한 뒤 verify를 성공시킨다(실제 DEV 사용 금지).
2. 기존 PAYDAY_JPA_TEST_DB_URL/USERNAME/PASSWORD를 개인 격리 DB로 설정하고 일반 테스트를 실행한다.
3. PAYDAY_AUTH_INTEGRATION_TEST=true로 `./gradlew test --tests '*AuthPostgresIntegrationTest'`를 실행한다(Windows gradlew.bat). 검토용 P01 활성화·비활성화는 테스트 트랜잭션에서만 수행하며 롤백한다.
4. JPA Seed CI에서도 같은 경로를 실행하고 XML의 비실행/실패 여부 및 원본 Seed verify를 확인한다. 실제 DEV 적용은 #70 승인, 활성화/폐기 경로와 접근 제한 확인 후 별도 진행한다.

## 운영 경계

JWT_SECRET은 런타임 주입만 사용하고 전체 WAS에서 동일한 승인 값을 유지한다. 운영 전 실제 비밀관리 경로와 공유 배포의 접근 제한·로그 정책을 Infra와 확인한다. 키가 교체되면 이전 JWT는 거절된다. 시연 계정 cost 12로의 교체/폐기는 승인된 별도 작업이며 기존 활성 DB를 수정하지 않는다. 비밀번호 노출 대응·서비스 레벨 로그인 시도 제한/게이트웨이 rate limit 정책 및 실제 운영용 인증은 이번 모의 로그인 범위 밖이다. 초기 적재와 시연 계정 활성화는 별개다.

## 공통 내부 오류 로그 (#71 연계)

`GlobalExceptionHandler.handleUnexpected()`는 예외 유형과 상위 최대 5개 코드 위치(클래스#메서드:줄 번호)만 ERROR 로그에 기록한다. 스택 위치가 없으면 확인 불가로 표시한다. 예외 메시지, Throwable 전체, 원인 및 suppressed 예외, 파일명은 기록하지 않아 입력값·DB SQL·JWT 등 상세 정보가 그대로 노출되지 않도록 한다. 고객 응답은 기존 HTTP 500 / COMMON_500 / 일반 오류 문구를 유지한다. #71 거래 분류의 내부 불변식 오류도 동일 정책으로 발생 위치를 추적하며 정확한 원인 문구는 로그에 기록하지 않는다. `GlobalExceptionHandlerTest`는 실제 로그 이벤트와 일반 응답을 검사한다. 두 PR 병합 후 회귀 테스트를 재실행한다.

## 12/04 대문자 ID 코드 전환 (#15)

대문자 영문·숫자 1~10자(소문자·공백·이메일 불허). 형식 오류 400, 서버 자동 대문자 변환 없음. 유효 형식의 미등록 ID·비밀번호 오류·비활성 계정은 동일 401. #15 코드 및 신규 DB CHECK 반영, DEV 배포·계정 활성화는 별도. [확정 정책](DECISIONS.md#1204-확정-계약), [DB 로그인 ID 적용 기준](../erd/v2.1/LOGIN_ID.md). 기존 비활성 P01~P05 Seed 및 내부 ID 유지. 단일·5인 활성화 스크립트는 PAYDAY/PAYDAY02~PAYDAY05로 전환. 기존 해시 검증·JWT·소유권·폐기 경로 유지. 격리 통합 테스트에서 형식 오류/유효 미등록 ID, 실제 5인 로그인, Swagger 패턴, 원본 롤백 및 DB CHECK를 확인하도록 보완했다. 실제 테스트 결과와 공유 환경 적용은 별도 확인.
