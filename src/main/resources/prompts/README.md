# AI 프롬프트 관리

최신 [성향별 v4 리뷰안](personas/README.md): 공통분석·푸딩·위비·두지 원문 4개. 00/05 미확보, 실제 호출 금지. 기존 v3의 loadWithCommon 자동 결합 사용 금지. [계약](../../../../docs/ai/personas/README.md).

## 기존 v3.0.0 리뷰 기준선 (이전 설계)

Notion의 최신 v3 원문 5개를 그대로 등록(끝 개행만 추가). 기본 실행 후보는 분야별 전문 AI 3개 + 총괄 AI. 아직 팀 승인 및 실제 연결 전이다. v1/v2는 Notion에 보존. 성향별 3개는 docs/ai/alternatives/strategy/에 참고용 보존, 기본 classpath 호출 제외.

| 역할 | 경로 |
|---|---|
| common | [common/financial-rules.md](common/financial-rules.md) |
| cashflow | [cashflow/system.md](cashflow/system.md) |
| debt | [debt/system.md](debt/system.md) |
| saving-investment | [saving-investment/system.md](saving-investment/system.md) |
| supervisor | [supervisor/system.md](supervisor/system.md) |

PR #38의 PromptLoader.loadWithCommon(rolePath)로 공통 규칙+역할 프롬프트를 조합하고, 서버가 선택한 출력 schema와 역할별 입력 JSON을 별도로 전달한다. 현재 LlmClient는 문자열 호출만 제공하므로 JSON 파싱/검증/DTO/호출 순서는 후속 구현이다. [계약 문서](../../../../docs/ai/AI_CONTRACT.md) 참고. 키/개인정보/검산 정답을 프롬프트 또는 로그에 넣지 않는다. 변경 시 프롬프트·schema·DTO·fixture·변경 이력 동시 검토.
