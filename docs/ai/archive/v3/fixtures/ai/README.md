# AI v3 형식 테스트 예시

shape/의 14개 JSON은 각 schema에 맞는 합성 데이터 예시이며 금융 계산 기대값이 아니다. 공통 입력과 일부 질문/재분석 예시는 원문을 사용하고, 출력은 주로 데이터 미조회/보류 형태를 검증한다. 성공 추천안의 금융 검산은 별도 팀 fixture 필요. invalid/ 6개는 의도적으로 잘못된 구조다.

| 파일 | 대상 schema | 거절 이유 |
|---|---|---|
| negative-money.json | common-input | negative-money |
| wrong-type.json | common-input | wrong-type |
| unknown-enum.json | cashflow-output | unknown-enum |
| extra-field.json | debt-output | extra-field |
| missing-required.json | supervisor-output | missing-required |
| claimed-verified.json | common-output | claimed-verified |

검증은 생성 단계에서 구현한 제한된 구조 검사로 수행했다. 표준 Draft 2020-12 검증기 및 Java 통합 테스트는 후속. 테스트 정답을 LLM 입력에 포함하지 않는다.
