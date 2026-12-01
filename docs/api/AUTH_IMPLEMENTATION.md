# #15 인증 구현 및 검증 가이드

기준: [API-28/01 OpenAPI](openapi.yaml), [API 규칙](API_RULES.md), [시연 운영안](../seed/v2.1/DEMO_SETUP.md), [#15](https://github.com/won-payday/backend/issues/15), #16/#18/#67/#70. 최신 ERD v2.1 검토안의 기존 users/finance_connection만 사용하며 스키마 변경 없음.

## 구현 범위

- POST /api/v1/auth/login: ID 영문·숫자 1~10자, 비밀번호 1~128자 입력 형식. 미등록 ID, 비활성 sentinel, 불일치, 지원하지 않는 해시/BCrypt 72 UTF-8 바이트 초과는 동일 401 INVALID_CREDENTIALS. raw BCrypt cost 12 고정, 미등록/비활성에도 cost 12 더미 해시 검증. 이메일·가입·갱신 API는 제외.
- 성공 응답은 기존 LoginData(accessToken, tokenType=Bearer, expiresIn=3600, user.id=문자열, user.name). user.id는 user_ 접두어의 문자열로 프론트는 파싱하거나 권한 판단에 사용하지 않는다. 고객의 실제 내부 ID는 서명된 JWT sub로만 인증 주체에 전달한다.
- 기존 환경변수 JWT_SECRET(승인된 무작위 32바이트 이상, 비밀관리 경로)만 사용한다. 설정 없음/짧음은 기본 빈 설정이 허용되는 로컬/DEV에서 로그인 503, 보호 API 인증 실패. prod 프로필은 JWT_SECRET 자체가 필수 설정이며 미주입 시 기동 실패할 수 있다. 기존 의존성 범위에서 JDK HMAC-SHA256 및 Jackson 엄격 파싱으로 서비스 자체가 발행한 고정 HS256 JWT만 허용한다. issuer/audience, 양수 sub, iat/exp, jti 및 서명 검증, 1시간 만료, 보호 요청마다 현재 raw BCrypt 해시의 키 기반 인증 지문 비교로 해시 교체/비활성화 이전 토큰을 거절한다. 해시/토큰/비밀번호 로그 금지. 비밀번호를 환경변수 기본값으로 두지 않는다.
- 기관 전용 API-12는 별도 기관 인증 구현 전 denyAll. Swagger 및 기존 health/prometheus 공개 경로 유지, 고객 보호 API는 검증된 CustomerPrincipal.userId만 사용한다. 실행 Swagger에는 bearerAuth를 등록하고 entry에 인증 요구를 표시한다. 401/403도 공통 JSON 응답, WWW-Authenticate: Bearer(401).
- GET /api/v1/entry: 유효 동의/연결 세 기관 미충족 → CONNECT, 모두 유효 → SETTINGS, completed=false. #60 원천 코드 0010001/MOCK:WOORI_CARD/MOCK:SECURITIES 사용. 약관/범위 실제 코드 및 최신 조회 그룹 완료 증빙은 #16, 급여·생활비/정기지출 완료 증빙은 #18/#16/API-11에서 연결한다. INTRO/DASHBOARD는 확인 가능한 상태 기준이 아직 없으므로 #15에서 추정하지 않는다. 분석 가능 여부 또한 entry 응답만으로 허용하지 않는다.

## 로컬/CI

1. 승인된 격리 PostgreSQL 17 payday_seed_review에 #13 스키마/제약/Seed를 적용한 뒤 verify를 성공시킨다(실제 DEV 사용 금지).
2. 기존 PAYDAY_JPA_TEST_DB_URL/USERNAME/PASSWORD를 개인 격리 DB로 설정하고 일반 테스트를 실행한다.
3. PAYDAY_AUTH_INTEGRATION_TEST=true로 `./gradlew test --tests '*AuthPostgresIntegrationTest'`를 실행한다(Windows gradlew.bat). 검토용 P01 활성화·비활성화는 테스트 트랜잭션에서만 수행하며 롤백한다.
4. JPA Seed CI에서도 같은 경로를 실행하고 XML의 비실행/실패 여부 및 원본 Seed verify를 확인한다. 실제 DEV 적용은 #70 승인, 활성화/폐기 경로와 접근 제한 확인 후 별도 진행한다.

## 운영 경계

JWT_SECRET은 런타임 주입만 사용하고 전체 WAS에서 동일한 승인 값을 유지한다. 운영 전 실제 비밀관리 경로와 공유 배포의 접근 제한·로그 정책을 Infra와 확인한다. 키가 교체되면 이전 JWT는 거절된다. 시연 계정 cost 12로의 교체/폐기는 승인된 별도 작업이며 기존 활성 DB를 수정하지 않는다. 비밀번호 노출 대응·서비스 레벨 로그인 시도 제한/게이트웨이 rate limit 정책 및 실제 운영용 인증은 이번 모의 로그인 범위 밖이다. 초기 적재와 시연 계정 활성화는 별개다.
