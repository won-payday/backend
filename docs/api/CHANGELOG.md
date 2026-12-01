# API 변경 이력

- 12/01 후속 보완: ID + 비밀번호 로그인 확정. 이메일 로그인 제외. API-28 경로와 요청 형식 유지, DB 로그인 ID 기준 명시. 팀 회의 안건을 사용자가 결정할 사항과 개발 담당 검토 사항으로 분리.

## v0.2.0-review — 2026-12-01
- 3-3 산출물의 기존 27개 경로·ID 기준으로 GitHub v0.1.0을 교체. API-28 로그인 및 API-29 실행 전 확인 추가. 29 operation, 83 schema. 내부 AI v4/ERD v2.1 대응.
- API-20 202 비동기 수정 비교, 상태/질문/후보/발언/승인/실행 및 점수/기존 확보금/가용액 보완. 공통 응답 envelope 유지. 이전 명세는 이전 커밋에서 보존.
- 정적 ref/ID/path parameter·56개 예시·10개 mock 구조 확인. 실제 API/DB/빌드/금융 검산 미실행; 리뷰 및 팀 확인 필요.

## v0.1.0 — 2026-11-30 (리뷰 초안)
- Issue #49, ERD 리뷰 PR #48 및 Spring AI 환경 PR #38 참조.
- OpenAPI 3.1 REST 계약 24개: 인증, 모의 금융정보, 설정, 급여, 분석/질문/수정/확정, 모의 실행, 대시보드·캘린더·이력.
- 기존 공통 응답 형식과 /api/v1 유지. 상태/오류/멱등성/소유권, 합성 예시, 실행 전 재확인, 로컬/DEV Swagger 가이드 추가.
- 승인된 계약/Controller/DTO/Entity/인프라/의존성 변경 없음. 기존 Notion 원본 URL은 미등록.
- 정적 생성 검사: operationId 유일, 모든 내부 $ref 해석, 요청·응답 예시의 구조·타입·필수 필드·enum·범위 검사. 공식 OpenAPI validator, YAML parser, 실제 Swagger UI, 로컬 Gradle, 금융 검산 및 DEV 호출 미수행.
