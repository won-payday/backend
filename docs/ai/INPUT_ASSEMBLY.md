# #24 AI 호출/입력 조립 기반 (v5)

> 12/04 목표와 입력 조립의 이전 구현 기록을 구분한다. 작업 시점의 최신 브랜치·PR·검증 결과를 다시 확인한다. 최초 조립 기반 작업의 원본 문서는 [이전 기록](https://github.com/won-payday/backend/blob/4f54f95beb52baa8c9232004aa294daa20893b58/docs/ai/INPUT_ASSEMBLY.md)에 보존한다. 이 문서 변경은 모델/DTO/프롬프트 변경이 아니다.

| 구성 | 책임 |
|---|---|
| FinancialDataQueryService / FinancialSnapshot | 고객 소유 금융정보 조회 및 내부 스냅샷; AI 요청 자체가 아님 |
| V5PromptRegistry | 14개 등록 키에 대해 팀 원문 → 공통 부록 → 단계별 부록 조립 |
| V5InputProjection | 공통/개인 답변 범위 분리 및 FACT_PACK 정규화. 기존 확보금 변환은 구정책 호환 구조이며 최신 배분 재원으로 사용하지 않음 |
| V5RequestAssembler / AnalysisFinancialInputs | 서버 선계산과 가명 참조를 ANALYZE/PREPARE 입력으로 투영 |
| V5ModelGateway | 활성화 확인 → 요청 JSON 검증 → LlmClient → 응답 검증. FACT_PACK 서버 원본, 공개 근거 범위, 비교 항목 ID 검증 |

## 현행 정책 및 구현 경계

- 선택 원금만 배분. 기존 잔액·미배분 월급·기존 목적성 확보금·월급 외 유입은 생활비/선택 예산/계획 합계에서 제외한다. 호환용 existing_funds/earmarks 및 금액 필드는 최신 경로에서 빈 배열/0 또는 검증된 호환 형태로 제한하고 실제 재원으로 계산하지 않는다.
- 동일 고객/run/data_version의 최신 동의·조회·설정과 원천 증빙, 마스킹된 payload 및 가명 근거 집합만 사용. DTO 전체 직렬화 및 실제 고객 식별자·적요·검산 기대값·비공개 답변 누출 금지. 만기 지급액/일자/상태는 자산 조회·캘린더 전용이며 AI 입력의 기존 노출 경계는 #24에서 제거/비재원 처리 및 검증한다.
- [AnalysisFinancialInputs](../../src/main/java/com/won/payday/ai/service/AnalysisFinancialInputs.java)의 ANALYZE 조립은 completed_salary_cycles, planned_flows, card_bills, prior_unexecuted가 빈 배열로 시작한다. #24에서 최신 논리 명세에 필요한 항목별 서버 출처/가명 투영과 검증을 연결한다. 비어 있다고 자료가 0건 또는 조회 성공이라고 단정하지 않으며, 불필요한 원시 자료를 무조건 추가하지 않는다.
- WireResult는 형식 검증을 통과한 내부 응답이지 금융 검산/승인 완료가 아니다. 질문의 필요성·ID·범위, CALC 허용 연산·대상·금액·일정·근거를 검증하고 Java가 계산한다. 세 후보 전체 PLAN 검산·VALID 및 첫 발표 3개 후 선택은 목표 계약이다. 고정 9턴 기반은 현행 목표와 다른 전환 대상이다. 전환 완료를 확인하기 전에는 기존 실행 제약을 함께 검토한다. 질문/CALC 재개와 선택형 회의의 실제 지원 여부는 #24/#21/#90 및 최신 코드·테스트에서 확인한다.
- 공급자 오류·형식 불일치와 서버 금융 검증 오류를 구분한다. 기존 재시도/타임아웃/lease 정책의 실제 동작과 새로운 호출 예산은 #24/#21/#58에서 대조한다. 미확인 값을 0원으로 확정하지 않는다.

## 남은 통합 및 활성화 조건

#24에서 12/04 제공 AI 입력 MD·프롬프트 14종·등록표 원문을 저장소와 대조하고, 서버 부록/스키마/검증기/실제 조립/fixture를 함께 정합화한다. 12/01 원문 대조 기록은 그 버전에 한정한다. #21 첫 발표 기준 READY, #90 선택형 의견, #22 수정 비교, #58 독립 검산/실제 모델·세션 회귀, #68 보안 검증과 연결한다. 원본 첨부·실제 실행 미확인 사항을 남기고 임의 승인하지 않는다. 등록표 activation_allowed=false 유지, 승인 전 실제 모델/거래 호출 금지.
