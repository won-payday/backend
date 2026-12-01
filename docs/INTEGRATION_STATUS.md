# 통합 개발 작업 분리 기록 (#64)

2026-12-02: 임시 통합 PR #65의 검증된 커밋 [589920f](https://github.com/won-payday/backend/commit/589920f8c1c2f4f24a36401fbbaee54bd8bcdcb4)를 기준으로 기존 기능 코드를 이슈별로 분리한다. 원본은 `chore/#64-integration-archive` 브랜치와 #65에서 보존한다. 전체 PR을 한 번에 머지하거나 작업을 완료 상태로 일괄 종료하지 않는다.

| 이슈 | 담당 코드 | 기준 |
| --- | --- | --- |
| #53 / #3 (PR #60) | 금융상품·고객 Seed, 적재 투영, 58건 독립 기대값 및 SQL 검증 | `07b0ab07de43e7ed01b39353fa95582662768a4c` |
| #14 (PR #66) | Entity/Repository 39개, 641컬럼, 공통 Enum/시간 클래스, 단위 검증 | `c494ad72e20dfd1f97f2d3b2ba613d3eefb158ea` |
| #24 | FinancialSnapshot, FinancialDataQueryService, V5PromptRegistry, 관련 테스트 | `2a0430fe39e79c37044b589f4be45eda83299d0e` |
| #13 | 격리 PostgreSQL·JPA 통합 검증 및 DB 변경 기준 | 이 문서의 변경 커밋 |

#60/#66은 각각 develop을 대상으로 하며, #24/#13은 선행 작업을 포함한 준비 브랜치에 전용 변경 커밋을 보존한다. 선행 PR이 squash merge된 후 최신 develop을 기준으로 **해당 이슈의 변경 커밋만** 적용하고 새 PR을 연다. 선행 코드를 중복 머지하지 않는다.

## 검증 및 미완료 범위

이전 #65 `589920f`의 일반 CI, JPA Seed 검증, PR 규칙 검사 통과 기록은 보존한다. 분리 커밋별 최신 CI는 별도 확인한다. #65 원본 금융 데이터, 독립 기대값 및 v5 등록표/계약 원본은 보존한다. 실제 금융 계산, LLM 호출·v5 입력 투영, 세션 CAS/TTL, REST 업무 서비스, 승인·실행, 공유 DB 이전·배포는 개별 이슈에서 구현한다. #19는 범위 제외 상태 유지.
