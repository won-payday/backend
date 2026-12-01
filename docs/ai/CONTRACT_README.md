# AI 프롬프트·JSON 계약

**최신 설계 검토안: [성향별 v4.0.0-review](personas/README.md)** (2026-12-01 11:17 기획, 미승인·미구현). 백엔드 계산·검증, AI 전략 판단. 실제 호출 전 00/05·원본 전달규약 확보와 검증 필요. 이전 v3 문서·리소스는 이력 및 기존 통합 PR 호환용으로만 유지한다.

## 기존 v3 리뷰 기준선 (이전 설계)

- [AI_CONTRACT.md](AI_CONTRACT.md): 계약 범위·원문/제안 구분·검증.
- [DATA_MAPPING.md](DATA_MAPPING.md): ERD와 API 필드 매핑.
- [ORCHESTRATION.md](ORCHESTRATION.md): 실제 AI 호출/검증/재분석 가이드.
- [CHANGELOG.md](CHANGELOG.md): 변경 이력.
- [원문 JSON](source-v3/README.md): Notion 9개 문서의 10개 예시.
- [프롬프트 원문](../../src/main/resources/prompts/README.md), [스키마](../../src/main/resources/schemas/ai), [형식 fixture](../../src/test/resources/fixtures/ai/README.md).

Spring AI 개발 환경 README는 PR #38의 기존 내용을 존중해 별도 파일로 두었다. 아직 팀 승인 전, 실제 Java 구현/DB/API/배포 변경 없음. ERD/API/AI 공통 환경 PR의 리뷰·병합 순서 확인 필요.
