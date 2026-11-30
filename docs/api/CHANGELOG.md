# API 변경 이력

## v0.1.0 — 2026-11-30 (리뷰 초안)
- Issue #49, ERD 리뷰 PR #48 및 Spring AI 환경 PR #38 참조.
- OpenAPI 3.1 REST 계약 24개: 인증, 모의 금융정보, 설정, 급여, 분석/질문/수정/확정, 모의 실행, 대시보드·캘린더·이력.
- 기존 공통 응답 형식과 /api/v1 유지. 상태/오류/멱등성/소유권, 합성 예시, 실행 전 재확인, 로컬/DEV Swagger 가이드 추가.
- 승인된 계약/Controller/DTO/Entity/인프라/의존성 변경 없음. 기존 Notion 원본 URL은 미등록.
- 정적 생성 검사: operationId 유일, 모든 내부 $ref 해석, 요청·응답 예시의 구조·타입·필수 필드·enum·범위 검사. 공식 OpenAPI validator, YAML parser, 실제 Swagger UI, 로컬 Gradle, 금융 검산 및 DEV 호출 미수행.
