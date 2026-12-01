# 거래 분류·현금흐름 정책 (#4)

## 구현 범위와 사용 방법

- `TransactionClassificationPolicy`: 같은 고객·동일 기준시점의 정규화 거래를 분류하고 소비 예측과 실제 계좌 변동을 구분한다.
- `TransactionSnapshotClassifier`: 기존 ERD v2.1 BankTransaction/CardUsage/CardBill/TransactionMatch를 정책 입력으로 변환한다. #16/#24에서 고객 소유권을 확인한 동일 조회 버전의 자료만 전달한다. 원거래/정정 ID 및 양쪽 이체 거래가 포함되어야 한다.
- #17의 고객 확인은 `confirm` 결과를 원거래 ID에 연결한다. 금액·거래일·원천 키는 변경하지 않는다. 변경이면 `invalidateFactPack=true`를 반환하고 #17/#22에서 분류 저장·새 factPackVersion 및 이전 후보/회의 무효화를 한 트랜잭션으로 연결한다. 이미 적용/승인한 계획은 변경하지 않는다.
- #20은 날짜별 실제 계좌 변동과 예정 의무를 별도 사용한다. 청구액/미납액/기납부/정기지출 및 예정 자동이체를 occurrence_key 및 CONFIRMED SCHEDULE_PAYMENT로 연결하고 실제·예정 금액을 두 번 합산하지 않는다. 해당 전망 계산과 REST API, 세션 갱신 자체는 이 PR에서 연결하지 않는다.

## 분류 및 집계

| 분류 | 소비 예측 | 실제 은행 계좌 변동 |
| --- | --- | --- |
| FIXED_LIVING | 포함 (월세, 보험료, 통신비 등 확인된 생활비) | 포함 |
| FIXED_SAVING | 제외, 별도 저축·투자 의무 | 포함 |
| FIXED_DEBT | 제외, 별도 대출 의무 | 포함 |
| VARIABLE_INCLUDED | 포함 (확인된 변동 생활비) | 포함 |
| VARIABLE_EXCLUDED | 평소 예측에서 제외, 원천 거래 보존 | 포함 |
| TRANSFER_DUPLICATE | 중복 소비 제외. 검증된 취소는 원소비 보정 | 본인 계좌 이체도 각 계좌에서 입출금 유지 |
| NEEDS_CONFIRMATION | 미확인 null, 예측에서 임의로 사용하지 않음 | 확인된 출금/입금 유지 |
| SALARY / OTHER_INCOME / UNKNOWN | 신규 급여와 일반 입금 분리 / 미확인 유지 | 확인된 이동 유지 |

- SALARY는 #54에서 회사·급여계좌·입금일과 대조한 확정 분류만 사용한다. 메모의 단어나 반복 금액만으로 급여/생활비/약정 납부를 단정하지 않는다.
- 신용카드 소비는 승인 건, 은행 결제 출금은 현금흐름으로 한 번씩. 체크카드는 확인된 DEBIT_CARD 매칭 시 카드 사용만 소비에 사용하고 은행 출금은 계좌 변동으로 유지한다. 카드 청구/상세는 소비 원천이 아니다.
- 내부 이체는 양쪽 계좌·입출금 방향·금액이 일치하고 CONFIRMED 관계일 때만 전체 외부 현금흐름 0원. 개별 계좌의 실제 출금과 입금은 각각 보존한다. 연결이 불완전하면 외부 현금흐름은 null.
- 적금 및 대출 거래 연결만으로 정기 의무로 단정하지 않는다. 확인된 정기 일정/약정과 분류가 필요하며 일회성 추가 상환을 정기 생활비에 포함하지 않는다.
- 동일 원천 키는 원천 종류+계좌/카드 범위에서만 중복 제거. 내용/ID가 상충하면 예외로 보류한다. AMBIGUOUS 또는 불완전 매칭은 미확인. 단순 날짜·금액 일치만으로 매칭하지 않는다.
- 취소/환불은 확인된 원거래·동일 계좌/카드·반대 방향·유효 날짜·누적 금액 이내인 경우에만 보정. 링크 없는 은행 취소(06/07), 정정 의미가 불명확한 카드 CORRECTED, 원거래 누락 또는 초과 환불은 검토 대상으로 남긴다. 원천에서 이미 취소된 카드 승인으로 확인되고 소비 미포함인 단독 행은 다시 차감하지 않는다. 부분 환불·정정 원천의 승인/취소/대체 의미는 #16에서 확인 후 정규화한다.
- 계좌 현금흐름과 전체 외부 현금흐름은 다른 값이다. 기존 seed의 내부 이체 cashflow_included=false는 전체 외부 집계 기준이며 개별 계좌 잔액을 0원으로 만들지 않는다. 기존 seed와 독립 기대값은 변경하지 않는다.
- API-10의 FIXED_SAVING_INVESTMENT는 DB FIXED_SAVING으로 변환해야 한다(#17). UNKNOWN은 미확인 답변으로 유지하며 0원 또는 거절로 저장하지 않는다. reviewRequired는 기술적 확인 필요이며 자동으로 고객 질문을 생성한다는 뜻이 아니다.

## 마스킹과 검증

AI에는 `MaskedBatch.rows()`만 사용한다. 거래/계좌의 DB ID, 원천 키, 적요, 수취인, 회사명, 날짜 원문은 보내지 않는다. run 기준 가명 토큰·상대일·정수 원·분류만 전달하며 `serverOnlyRefs`는 서버 내부에서 유지한다. #24가 v5 wire DTO로 투영한다. 다른 고객의 자료를 섞지 않도록 조회·소유권·버전 검증이 선행되어야 한다.

T01~T05는 기존 verification/v1/case-inputs.json 및 expected-results.json을 직접 읽는 단위 테스트로 연결했다. 기존 기대값은 변경하지 않았다. 추가 경계 테스트는 독립 기대값 팀 확인이 필요하며, 전체 Gradle/DB/API/LLM 연동 검증은 별도다.

근거: [#4](https://github.com/won-payday/backend/issues/4), [12/01 기획](https://app.notion.com/p/4293c9cbb5a480829c85ce07a0053841), [팀 거래 분류 리서치](https://app.notion.com/p/4283c9cbb5a480618302e8cf73df0920), [ERD v2.1 데이터 사전](../erd/v2.1/DATA_DICTIONARY.md), [AI 입력 매핑](../ai/personas-v5/INPUT_MAPPING.md), [API 계약](../api/openapi.yaml). 최신 ERD는 검토안 상태로 스키마 변경은 없다.
