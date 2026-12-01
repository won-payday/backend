# AI 프롬프트·JSON 계약

> **최신 기준은 [v5 최종 기획 검토안](personas-v5/README.md)입니다.** 아래 내용은 이전 계약의 보존본입니다. 기존 10회/RESPOND/FINALIZE·목표 점수·분석 이력 저장 규칙은 신규 구현에 사용하지 않습니다. 첨부 원문 대조 전 실제 호출 금지.

## 기존 v3 리뷰 기준선 (이전 설계)

- [AI_CONTRACT.md](AI_CONTRACT.md): 계약 범위·원문/제안 구분·검증.
- [DATA_MAPPING.md](DATA_MAPPING.md): ERD와 API 필드 매핑.
- [ORCHESTRATION.md](ORCHESTRATION.md): 실제 AI 호출/검증/재분석 가이드.
- [CHANGELOG.md](CHANGELOG.md): 변경 이력.
- [원문 JSON](source-v3/README.md): Notion 9개 문서의 10개 예시.
- [프롬프트 원문](../../src/main/resources/prompts/README.md), [스키마](../../src/main/resources/schemas/ai), [형식 fixture](../../src/test/resources/fixtures/ai/README.md).

Spring AI 개발 환경 README는 PR #38의 기존 내용을 존중해 별도 파일로 두었다. 아직 팀 승인 전, 실제 Java 구현/DB/API/배포 변경 없음. ERD/API/AI 공통 환경 PR의 리뷰·병합 순서 확인 필요.
