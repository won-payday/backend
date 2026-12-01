# Mock repayment quotes & independent verification (2026-12-01)

Refs #53, #58, #3; ERD #48 / AI contract #52의 이전 검토본 기준(당시 상태 보존). 현재 구현은 최신 v2.1 및 v5를 기준으로 한다. Existing public product master is retained. No real customer, bank quote, payment or API key. All dates replay 2026-11-25 KST.

- `repayment_quotes.json`: 3 normal P01 MOCK_BANK quotes and 3 isolated exception quotes. Q001 11/25 KRW 1,000,000 + 4,909; Q002 12/1 KRW 1,000,000 fee 0; Q003 12/1 KRW 500,000 fee 0. Fee 4,909 and exemption renewal are demo assumptions, not confirmed bank results. Q004/L09 settlement 3,000; Q005/L11 expired; Q006 partial/null. Future-date quotes are indicative and must be rechecked on execution date. accruedInterestAmount is informational, never add twice. Quote with date/principal mismatch, missing, partial or expired cannot be used to execute.
- `seed_repayment_quotes.sql`: v1.1 단독 견적 재현용. v2.1 고객 SQL에 Q001~Q003이 포함되어 별도 실행 금지. normal quotes only, requires an already-created synthetic loan matching the scenario and explicit local user ID. Aborts on mismatch/existing quote keys. No DDL, no shared DEV/PRD execution. Edge variants are test-only; do not insert into P01 simultaneously. SQL has not run against PostgreSQL.
- `src/test/resources/fixtures/verification/v1/debt-inputs.json`: 7 complete debt-input payload examples, stored as keyed objects; select one value per request. Loan contract mock appliedTermsId is a logical placeholder not the latest public master; backend must link a separately created mock contract version. Exact customer database and mapper not yet available. Scheduled due date and planned amount are mock additions; principal/interest breakdown unknown, not fabricated. Analysis budget comes from existing sheet P01; comparison end 1/5 is separate from next payday 12/24.
- `case-inputs.json`: 58 scenario inputs including all 47 existing sheet tests and additional cases. Non-debt cases are scenario specs, not complete production DTOs. `expected-results.json`: independent expected values, never sent to LLM. `validation.json`: static checks only. 
- Existing verification workbook P01 uses 1,250,000 living / 500,000 required debt; Notion original C05/C08/C11 uses 1,500,000 / 300,000. Preserve separate scenarios; both salary 3,200,000. C02 mandatory shortfall 100,000 vs preferred-plan shortage 150,000 including voluntary 50,000. I03 policy unresolved; no automatic pass. L02/L12 round nearest KRW tolerance 1; savings truncate after sum; ratios tolerance 0.0001. C08 components rounded separately. 
- Test statuses all NOT_RUN. Run actual LLM/Controller, record model, prompt version, snapshot, actual value, result and evidence. A/T/M and non-debt cases require team adapter/manual checks. Static calculations are not LLM PASS. Original test IDs retained.
- Sources: 우리은행 적금·대출 상품별 실제 약정 추가 리서치 v2 (sections 5-2 to 5-6), 금융 테스트 케이스, WON 페이데이_독립 검산, backend #53/#58, PR #48/#52. Internal Notion links omitted per repository convention.

## 2026-12-01 후속 확인

작성자 로컬 test/build 및 개인 PostgreSQL 참고 DDL/상품/고객 SQL 실행 성공 로그 확인. PR #60 기존 CI 성공. 독립 검산 58건은 여전히 실제 LLM 결과 NOT_RUN. 8개 대출 입력 정적 검사 통과, 나머지 전문/총괄 입력 DTO는 구현 필요. [통합 계약 대조](review/INTEGRATION_CHECK_2026-12-01.md). 이전 NOT_RUN 기록은 최초 생성 당시의 상태.

## #58 구현 시 주의 사항 (12/02)

- 기존 독립 기대값 58건은 그대로 보존하고 모델 입력에는 넣지 않습니다. 원화 금액은 long/Long, 비율·금리는 BigDecimal로 JSON 숫자 원문에서 직접 역직렬화합니다. I01의 postRiskRatio 및 허용 오차 0.0001도 BigDecimal로 비교합니다. double/float 경유 또는 구현 결과를 기대값으로 복사하지 않습니다.
- I01의 위험자산 비율과 I03의 기존 투자성향 정책은 최신 F04/F05의 평가액 가중 내부 점수와 동일한 지표가 아닙니다. 현재 정책 적용 여부를 대조하고 독립 근거로 새 검산 사례를 추가합니다. I03은 팀 확인 전 자동 PASS 금지입니다.
- 최신 F04/F05: 공시 위험등급을 7에서 빼고 분류된 원화 평가액을 가중치로 사용. 생활비·대출·상환 대기금·등급 미확인 자산 제외, 분모 0이면 점수 미산출. 증권계좌 입금(미투자 예수금)과 매수 가정은 분리합니다. 공식 상품 등급과 서비스 내부 지표를 구분하고 화면에는 점수 숫자·목표 입력 대신 현재 위치를 표시합니다.
- 실제 Java 금융 계산·AI/API/DB 통합 검증은 #58에서 실행합니다. 이 PR의 격리 Seed 적재 CI와 별개입니다.

### 예외 견적 테스트의 실제 참조 경로

#55/#58에서는 테스트 클래스패스의 `fixtures/verification/v1/debt-inputs.json`([파일](../../../src/test/resources/fixtures/verification/v1/debt-inputs.json))에서 아래 시나리오의 `repaymentQuotes`를 사용합니다. 같은 디렉터리의 `case-inputs.json`, `expected-results.json`에서 기존 테스트 ID를 조회합니다. `docs/seed/v1/repayment_quotes.json`은 원천 보존본이며 별도 런타임 참조·복제 또는 기본 시연 DB 적재를 하지 않습니다.

| 테스트 ID | 입력 객체 키 | 예외 견적 ID | 기존 검증 기준 |
| --- | --- | --- | --- |
| L09 | `L09` | Q004-L09 | 정산이자 3,000원 포함, accruedInterest 중복 합산 금지, 총출금 1,003,000원·100만원 예산으로 실행 불가 |
| L11 | `L11` | Q005-L11 | 2026-11-25 12:00 KST 기준 만료, 실행 금지 및 재견적 |
| L-PARTIAL | `PARTIAL` | Q006-PARTIAL | 미확인 비용과 총출금 null, 실행 금지 |

세 예외 견적의 테스트 입력과 원천 보존본의 값이 일치함을 정적으로 대조했습니다. 기존 독립 기대값 58건은 수정하지 않았고 실제 Java/AI 테스트 결과는 별도입니다.

프롬프트 주입 검증은 금융 검산과 분리하여 #68 및 [보안 fixture](../../../src/test/resources/fixtures/verification/security/README.md)를 사용합니다. 실제 실행은 #24의 입력/응답 검증 구현 후 진행합니다.
