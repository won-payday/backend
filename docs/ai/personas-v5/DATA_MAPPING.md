# DB·REST·Java 연계 작업 (2026-12-04)

| 데이터 | 현행 목표 저장 경계 | 관련 작업 |
|---|---|---|
| 고객 계좌·거래·계약·상품·원화 평가액·위험등급 | 금융 원천 및 최신 스냅샷 보존, 정상 551행 Seed | #16/#53/#24/#70 |
| 공통 분석 context/fact_pack/계산/질문/답변 | 기한부 analysis_session | #24/#21 |
| 세 VALID 후보·첫 발표 3개·선택형 의견·수정 비교·비공개 답변 | 현재 세션, 영구 DB 저장 제외 | #21/#90/#22 |
| 선택/적용 계획 | 선택·미리보기 세션, 최종 적용 시 급여별 영구 계획. 계획 버전·승인/실행 증빙 연결 | #22/#91 |
| 승인·항목·실행 | 영구 보존, 완료/미확인 거래 보호. KEEP와 직접 실행 구분 | #57/#92/#23 |
| 기존 잔액·목적성 확보금·미배분 급여·월급 외 유입 | 배분·생활비 계산 제외. 기존 원천 잔액/만기 정보 보존, 만기 지급 정보는 조회/캘린더 전용 | #24/#56/#23 |
| 목표 점수 | 입력/저장/비교 제외, 현재 구성 지표 유지 | #56 |

## API 연계

API-15/16: ANALYZE → PREPARE → 세 VALID → OPENING 3개 → READY. API-17 질문, API-18 후보 조회, API-19 선택, API-32 고객 요청 의견(같은 후보/상대·자료 버전 재사용), API-20 수정 비교, API-30 최종 적용, API-31 취소. GET/다시 보기 추가 AI 호출 없음. API-21/29/22/23 승인·실행 전 확인·모의 실행·조회, API-24/25/26/27 홈·캘린더·이력·상세. REST 세부 요청/응답은 [목표 API 명세](../../api/README.md) 및 [FE 가이드](../../api/FRONTEND_GUIDE.md)를 따른다. 적용·승인·실행의 결과는 서로 다르다.

## Java 연계와 실제 구현 경계

기존 FinancialSnapshot/V5PromptRegistry/V5ModelGateway/AnalysisFinancialInputs/AnalysisWorkflow 기반을 재사용한다. 모델 snake_case ↔ REST camelCase를 구분하고 원문 필드/서버 가명 ID/검증 상태를 섞지 않는다. 실행 코드의 전환 대상인 고정 9턴·13회 기반의 전환은 #24/#21/#90과 원문/스키마/검증기·회귀 테스트를 대조한다. #97 최초 조회 및 #99 상세·적용 후 조회는 관련 변경 이력이다. 최신 PR·브랜치·Controller/DTO/테스트를 조회하여 구현 상태를 확인하며 실제 DEV 성공을 가정하지 않는다.

[입력 매핑](INPUT_MAPPING.md) · [저장 계약](../../erd/v2.1/STORAGE_CONTRACT.md) · [이전 기록](https://github.com/won-payday/backend/blob/4f54f95beb52baa8c9232004aa294daa20893b58/docs/ai/personas-v5/DATA_MAPPING.md) (구정책/기존 PR 설명).
