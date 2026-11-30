# DB 금융정보를 AI 입력으로 만드는 방법 — #64 / Draft #65

## 쉽게 이해하기

DB의 고객 데이터 전체를 AI에 그대로 보내지 않습니다. 먼저 고객별 데이터를 읽어 공통 금융정보 객체를 만들고, 현재 검토 중인 분야별 AI에게 필요한 항목만 JSON으로 전달합니다.

```mermaid
flowchart TD
    DB[PostgreSQL] --> Q[FinancialDataQueryService]
    Q --> S[FinancialSnapshot]
    S --> A[SpecialistInputAssembler]
    A --> CF[입출금 입력]
    A --> D[대출 입력]
    A --> SI[저축투자 입력]
    CF --> V[JSON 형식 검사]
    D --> V
    SI --> V
    V -. 실제 모델 호출은 후속 .-> O[전문 AI 결과]
    O --> SU[SupervisorInputAssembler]
    SU --> F[총괄 입력 JSON]
```

## 파일과 책임

| 파일 | 설명 |
|---|---|
| FinancialDataQueryService | 고객 소유권 조건 Repository 및 고객 적용 약정으로 28개 테이블의 자료를 읽음. 읽기 전용 트랜잭션, 77개 참조 검증, 조회 범위별 최신 상태 요약 |
| FinancialSnapshot | AI 구조에 독립적인 금융정보 객체. DB 내부 ID를 갖고 있으므로 HTTP 또는 LLM에 직접 직렬화하지 않음 |
| InitialAnalysisContext | 서버가 확인한 급여 거래, 배분 원금, 가용액, 다음 급여일, 비교 종료일, 과세 기준, 기존 확보금 확인 상태 |
| SpecialistInputAssembler | 현재 v3 분야별 후보의 세 가지 JSON 입력 조립. 한 분석의 공통 ID/시점 유지 및 참조 ID 가명화 |
| PreparedAnalysisInputs | 세 전문 입력과 총괄 공통 데이터, 서버 전용 참조표 및 대출 AI 필요 여부 |
| AiInputDto | 역할별 JSON 계약을 따르는 읽기 전용 전달 객체. null 유지 |
| AiJsonSchemaValidator | 현행 14개 JSON Schema에서 실제 사용하는 구조 규칙의 로컬 검사, 외부 참조/지원하지 않는 키워드 거절. 공식 범용 Draft 2020-12 검증기는 아님 |
| SupervisorInputAssembler | 세 전문 결과의 형식·분석 ID·시점·버전을 검사하고 총괄 입력 생성 |

## 코드 사용 예시

아래 코드는 내부 서비스에서 호출하는 형태입니다. 인증·업무 API와 실제 모델 호출은 아직 연결되지 않았습니다.

```java
FinancialSnapshot snapshot = financialDataQueryService.read(authenticatedUserId, dataAsOf);
// 서버가 확인한 초기 분석 조건 및 기존 확보금 확인 자료를 전달한다.
PreparedAnalysisInputs prepared = specialistInputAssembler.prepare(snapshot, initialContext);
String cashflowJson = aiJsonSchemaValidator.encode(prepared.cashflow());
// debt(), savingInvestment() 동일.
// 실제 전문 결과 3종이 준비된 후 supervisorInputAssembler.prepare(...)을 호출한다.
```

## 데이터 처리 기준

- 계좌·거래·상품 등 내부 숫자 ID를 요청 단위 가명으로 변환하고 역매핑은 서버에만 남긴다. 고객 이름, 이메일, 비밀번호, 계좌/카드번호, 원문 적요, 실제 인증정보는 입력에 포함하지 않는다. 원본 Entity와 전체 스냅샷은 모델에 보내지 않는다.
- 급여계좌에서 확인된 월급 거래만 허용하고 이미 확정된 거래, 잘못된 고객 ID, 잔액 초과, 미확인 기존 확보금은 거부한다. 원화 외 자산은 환율 계약 미정이므로 입력 생성을 보류한다.
- 과거 급여일 사이 실제 완료된 최대 3개 주기를 구성하며 조회 범위가 부족하면 PARTIAL로 표현한다. 카드 승인과 카드대금 출금을 구별한다. 스케줄에 연결된 예정 현금흐름 및 상환 일정은 같은 참조 토큰을 공유한다. 미확인 미청구액/만기 지급액은 임의 생성하지 않는다.
- 대출 조회 성공 0건과 실패를 구분한다. 조회가 완전히 성공하고 실제 상환할 원금·미납이 없다는 근거가 있을 때만 대출 AI 생략 가능 신호를 제공한다. NOT_APPLICABLE 결과 생성과 실제 호출 제어는 다음 작업이다.
- 계약 약정의 선택된 정책 필드와 금융 상태, 견적의 기준일·유효기간을 보존한다. 견적이 만료되면 UNKNOWN, 실행 예정일이 유효기간 이후면 PARTIAL로 전달한다. 실제 실행 전 재견적은 후속 작업.
- 현재 계약은 최초 분석(INITIAL)만 구현한다. 다음 급여일·비교 종료일·가용액·과세 기준은 서버가 검증해 전달한다. 확정된 미래 지급 재원, 고객의 추가 생활비 계좌, 사용자 선호/질문 답변/수정/재분석, 미청구 추정, 자산 범위 최종 정책 등 미확정 항목은 기존 계약을 유지하며 후속에서 연결한다.
- 기존 P01/P04 적금 확보금 25만 원은 고객 profile 입력 자료에는 있으나 현재 SQL로 적재된 allocation_item에는 없다. 코드가 이를 0원으로 해석하거나 해당 고객에 하드코딩하지 않도록 ReservationEvidence(확인 완료 여부 및 예정 지출별 금액)를 별도 서버 입력으로 받는다. 테스트는 기존 합성 profile 자료를 읽어 검증된 예정 지급 ID와 연결한다. 실제 업무 API에서 이 자료를 공급·저장하는 경로는 후속으로 확정해야 한다. 확인 불가 또는 기존 확정 항목과 중복 시 입력 생성을 거부한다.
- 별도 금융 계산 엔진은 구현하지 않는다. 원화·합계·잔액·저장 자료 무결성 검증과 실제 LLM 금융 판단의 독립 기대값 비교를 구분한다. 검산 정답은 운영 데이터에 포함하지 않는다.

## AI 구성 변경

현재 분야별 구조는 미승인 개발 후보이다. 다른 구조가 채택되면 FinancialSnapshot과 고객 조회 서비스를 재사용하고, AI별 변환기/프롬프트/스키마/총괄 호출 흐름을 수정한다. 현재 다른 구조의 실제 호출은 구현하지 않았다. OpenAPI, ERD, 프롬프트 원문, Schema 원문, Seed, 기대값 파일은 이번 작업에서 변경하지 않았다.

## 검증

- 일반 테스트: 기존 14개 정상 형식 예시, 6개 비정상 예시, JSON 중복 키 및 뒤따르는 데이터 거부, 조회 상태 요약.
- 격리 PostgreSQL 검증: 기존 28개 테이블 506행 적재 확인, P01~P05 실제 DB 조회 및 전문 3종 JSON 조립, P01 입력 자료 일치, 대출 없음/실패 구분, 기존 확보금/타 고객 급여 차단, 만료 견적, 총괄 입력과 분석 ID 일치 확인.
- GitHub Actions JPA Seed 검증에서 개별 테스트 XML을 확인해 필요한 테스트가 생략되지 않았는지 확인한다.
- 실제 LLM, 58개 독립 금융 검산, 업무 API 및 공유 DEV는 이 단계에 포함되지 않는다.

