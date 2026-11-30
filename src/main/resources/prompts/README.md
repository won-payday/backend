# AI 프롬프트 관리

최종 팀 프롬프트를 확정 후 등록한다. 경로 제안: common/financial-rules.md, cashflow/system.md, debt/system.md, saving-investment/system.md, supervisor/system.md. LLM은 금융 계산·전략 담당, 백엔드는 입력 전처리 및 기본 무결성 검사. 공통 JSON 계약과 테스트 fixture를 함께 갱신한다. 원본 개인정보와 검산 정답을 프롬프트에 넣지 않는다.

PromptLoader는 서버 내부에서 정한 상대 .md 경로만 허용한다. smoke/system.md는 연결 확인용이며 금융 분석 프롬프트가 아니다. 최종 프롬프트와 JSON 계약은 별도 작업에서 등록한다.
