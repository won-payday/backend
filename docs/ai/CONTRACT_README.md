# AI v3 프롬프트·JSON 계약 (리뷰 중)

- [AI_CONTRACT.md](AI_CONTRACT.md): 계약 범위·원문/제안 구분·검증.
- [DATA_MAPPING.md](DATA_MAPPING.md): ERD와 API 필드 매핑.
- [ORCHESTRATION.md](ORCHESTRATION.md): 실제 AI 호출/검증/재분석 가이드.
- [CHANGELOG.md](CHANGELOG.md): 변경 이력.
- [원문 JSON](source-v3/README.md): Notion 9개 문서의 10개 예시.
- [프롬프트 원문](../../src/main/resources/prompts/README.md), [스키마](../../src/main/resources/schemas/ai), [형식 fixture](../../src/test/resources/fixtures/ai/README.md).

Spring AI 개발 환경 README는 PR #38의 기존 내용을 존중해 별도 파일로 두었다. 아직 팀 승인 전, 실제 Java 구현/DB/API/배포 변경 없음. ERD/API/AI 공통 환경 PR의 리뷰·병합 순서 확인 필요.

## 2026-12-01 통합 Draft 구현

[DB 금융정보 → AI 입력 조립](INPUT_ASSEMBLY.md): 공통 조회, 최초 분석의 전문 3종 및 총괄 입력, 검증 방법과 미확정 항목. 기존 계약은 리뷰 후보이며 실제 모델 호출은 후속입니다.

