# 페이데이 개발 기준

[기술 설계 및 구현 근거](engineering/README.md) · [트러블슈팅 사례](engineering/CASE_STUDIES.md) (2026-12-12 코드·PR·검증 이력의 탐색용 문서; 기존 확정 계약 우선).

> 이 문서는 현행 작업의 진입점이다. 정책 개정일(12/04)과 구현·병합·배포·검증 상태는 별개다. 작업 시점에 [최신 develop](https://github.com/won-payday/backend/tree/develop), [열린 PR](https://github.com/won-payday/backend/pulls), [CI 기록](https://github.com/won-payday/backend/actions)을 확인한다. 문서에 인용된 고정 커밋은 변경 이력 또는 특정 검증의 재현 근거로만 사용한다.

## 기준 우선순위

1. 팀이 직접 확정한 최신 정책·변경 결정.
2. 팀 지정 단계별 기능 명세 및 첫월급 선택원금 최종 기획 ZIP, 최신 AI 입력·프롬프트 제공본(12/04).
3. 저장소의 [API 결정](api/DECISIONS.md), [목표 API 명세](api/README.md), [ERD](erd/README.md), [AI 계약 안내](ai/personas-v5/README.md).
4. 구현/배포 사실은 실제 해당 브랜치의 코드·PR 머지 상태·테스트 결과·환경에서 각각 확인한다. 계약의 불일치는 보고하고 금융 정책·호환성 변경은 임의 결정하지 않는다.

이전 Life Planning 및 페이데이 구정책은 보존용이다. 제목이 최종이거나 PR이 열려 있다고 현재 구현/승인/배포의 근거로 사용하지 않는다.

## 현재 확정된 MVP 정책

- 우리은행 월급 1건의 고객 선택 금액만 배분. 입금 전 잔액·미배분 급여·기존 목적성 확보금·만기금 등 월급 외 유입은 생활비 필요액에서 빼거나 선택 예산/배분 합계에 더하지 않는다.
- 최근 완료 급여 주기 3개로 분석. 생활비(다음 급여 전 미납 카드 청구 포함), 약정 원리금, 적금 자동납입, 증권 정기이체를 중복 없이 우선 배정한다. 필수액이 선택 원금보다 크면 부족액 안내·후보 차단. 기관 자동 처리분 KEEP, 추가분만 직접 모의 실행.
- 급여일 1~31일, 없는 날짜는 말일 보정 후 주말·대한민국 공휴일이면 직전 영업일. 실제 입금 원천 우선; 기관 납부/만기에는 급여일 보정 규칙을 임의 적용하지 않는다. 알림 수신과 거래처는 선택, 정기 생활비만 편집 가능.
- 세 기관의 유효 동의·조회 증빙 확인. 실패/미확인과 확인된 미보유·0원 구분. 계약 만기일은 상품 약정 조건으로서 Java의 이자·우대조건 계산에 사용한다. 만기 지급액·지급 예정일·지급 상태는 자산 조회·캘린더 전용이며 생활비·선택 예산·배분 재원과 AI 입력에서 제외한다.
- 자산 구성 지표는 예적금·증권 예수금·투자상품 기준, 입출금 통장 제외. 목표 점수 입력 없음. 매수 가정은 방향만 설명하고 증권계좌 이체까지만 모의 실행(실제 매수·금융거래 없음).
- Java가 금융 계산·검증, AI는 검증된 값으로 전략 판단·비교·설명. 공통 분석 1개 + 푸딩·위비·두지 3개, 세 후보 VALID 후 첫 발표 3개로 선택 가능. 고객 요청 조합만 반박/재반박 생성·재사용. 기본 7회, 최대 19회(질문/CALC/재시도/수정 비교 제외); 첫 발표 최대 90자, 이후 최대 120자, 줄 수 제한 없음. 회의 중 고정안 변경 금지.
- 현재 분석·질문·후보·발언·수정 비교는 PostgreSQL 기한부 세션만 사용. 적용·취소·만료 시 임시 정보 삭제; 최종 적용안·승인·실행 증빙 영구 보존. 완료 또는 처리 중 거래가 있는 계획 단순 덮어쓰기 금지. [저장 계약](erd/v2.1/STORAGE_CONTRACT.md).
- 시연은 정상 P01~P05 합성 Seed와 최신 독립 기대값 기준. 과거 58건의 원본 및 구정책/예외 fixture 보존, 기획 설명용 숫자나 FE 화면 Mock은 실검산 정답이 아님. [Seed](seed/v2.1/README.md), [최신 잔여 급여 독립 기대값](../src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json), [이전 선택 원금 기대값](../src/test/resources/fixtures/verification/v2.1/selected-principal-expected.json).

## 기능별 확인 경로 및 변경 이력

아래 표는 기능과 관련 자료를 찾기 위한 안내다. PR 번호는 변경 이력·추적 근거이지 현재 진행 상태나 실제 서비스 가용성을 뜻하지 않는다. 작업 전 해당 PR과 Issue, 최신 대상 브랜치의 코드 및 테스트를 조회하여 최신 상태를 확인한다.

| 구분 | 확인할 구현·변경 근거 |
| --- | --- |
| 기반 | [#89](https://github.com/won-payday/backend/pull/89): 선택 원금 금융 계산, 검산·세션 기반 변경. 실제 모델/DEV 검증은 별개 |
| 급여일·만기 / 로그인 | [#93](https://github.com/won-payday/backend/pull/93), [#96](https://github.com/won-payday/backend/pull/96): 직전 영업일·만기 조회, 대문자 영문/숫자 ID 1~10자. 시연 계정 활성화와 배포 확인 |
| ERD·Seed | [현행 ERD](erd/README.md), [정상 시연 Seed](seed/v2.1/README.md). 실제 버전·개수·승인 상태·공유 DB 적용은 각각 확인 |
| AI | [AI 계약](ai/personas-v5/README.md) 및 #24/#21/#90. 최신 원문·등록표·질문/CALC 재개·선택형 회의 구현을 코드/테스트와 대조. #58/#68 검산·보안 및 승인 전 모델 활성화 금지 |
| 조회 | [#97](https://github.com/won-payday/backend/pull/97), [#99](https://github.com/won-payday/backend/pull/99): 최초 홈·원천 캘린더·이력·영구 상세 및 적용 후 조회 변경 이력. [조회 구현](api/DASHBOARD_IMPLEMENTATION.md)에서 실제 저장·실행 연결 및 제한을 확인 |
| 적용·실행 | #22/#91/#57/#92/#23: 선택·수정·최종 적용·승인·실행/복구 및 조회 연결. #70 DEV DB 및 FE 통합 검증 확인 |

[API 계약](api/README.md)의 x-contract-status, 카탈로그, Controller/DTO/테스트 및 대상 환경의 Swagger/실제 응답을 함께 확인한다. 문서만으로 완료 여부를 단정하지 않고, 고정 시점의 검증을 이후 커밋이나 다른 환경에 확대 적용하지 않는다.

## 저장소 내 관리 문서

- [최종 산출물 정합화 및 인수 범위](FINAL_DELIVERY.md).
- [CI 변경 영향별 실행 및 전체 후보 검증](ci/CI_SCOPE.md).

- [팀 공통 컨벤션](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md), [백엔드 AI 작업 지침](../AGENTS.md).
- [DB 관리 규칙](erd/DB_RULES.md), [ERD 관리](erd/README.md), [계산 계약](erd/v2.1/CALCULATION_CONTRACT.md).
- [API 계약](api/README.md), [프론트 연동 가이드](api/FRONTEND_GUIDE.md), [정책 통합 변경 이력](api/POLICY_INTEGRATION.md).
- [AI 계약](ai/CONTRACT_README.md), [프롬프트 관리](../src/main/resources/prompts/README.md), [LLM 공급자 교체 및 내부망 전환 설계](architecture/LLM_PORTABILITY.md), [이전 기획 보관](archive/life-planning/README.md).

## 내부 원본 자료 관리

최신 기획·팀 피드백·상품 약정·독립 검산·기능/DB 산출물·첨부 원문은 팀 내부에서 확인한다. GitHub에는 내부 Notion/Sheets/Drive URL을 등록하지 않는다. 원본 자료는 명칭·기준일·공개 가능한 저장소 경로로만 참조한다. 이전의 원본 링크 등록 TODO는 폐기하며, 실제 원본 접근/대조가 불가능하면 보고한다.
