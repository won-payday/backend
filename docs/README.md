# 페이데이 개발 기준

- [최신 기획안](https://app.notion.com/p/4283c9cbb5a480c78dd9df482b4ff961)
- [팀 피드백 및 거래 분류](https://app.notion.com/p/4283c9cbb5a480618302e8cf73df0920)
- [상품 약정 리서치](https://app.notion.com/p/4273c9cbb5a48059b190c31c8662ff36)
- [AI 판단 기준](https://app.notion.com/p/2aa3c9cbb5a48285985581cdea909d7f)
- [DB 보완](https://app.notion.com/p/ee03c9cbb5a483288c7881130c6ea82b)
- [테스트 설계](https://app.notion.com/p/7183c9cbb5a483ba80ef01558b13b33b)

팀 피드백의 월급 한정/비상금 제외/최근 3개 급여 주기 결정을 MVP 기준으로 사용한다. 금융 계산은 LLM 담당. 별도 금융 계산 엔진은 후속 개선. 상환 견적·투자 실행 범위·분석 버전 저장 정책은 팀 확인 필요.

ERD와 프롬프트의 확정본은 Git에서 관리하고 변경 시 관련 Entity/DTO/API/테스트를 함께 수정한다. 기존 Life Planning 문서는 archive 참고용이다.

## 저장소 내 관리 문서

- [DB 관리 규칙](erd/DB_RULES.md): #31에서 확정 경로로 반영한 문서 (세부 제안은 팀 합의 필요)
- [ERD 관리](erd/README.md)
- [API 계약](api/README.md)
- [AI 프롬프트 관리](../src/main/resources/prompts/README.md)
- [이전 기획 보관](archive/life-planning/README.md)
