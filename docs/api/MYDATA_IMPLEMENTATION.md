# #16 세 기관 모의 연결·조회·자산 조회 — 구현 검토안

> 근거: [API 계약](openapi.yaml), [팀 합의 필요 항목](DECISIONS.md), [ERD 저장 계약](../erd/v2.1/STORAGE_CONTRACT.md), 12/01 최종 기획안 F02~F09 및 단계별 기능 명세. **검토안이며 정책·스키마 승인이 아니다.** 실제 마이데이터 기관에 접속하지 않는다.

## API 구현 및 연결

| API | 동작 |
|---|---|
| API-02 POST /consents | 고객 JWT, 멱등 키, 기관·범위·약관·동의 여부 검증. 최신 연결과 불변 접수 기록을 원자적으로 저장. 같은 키/본문은 원래 결과, 다른 본문은 409. 거절/철회는 기존 조회 권한을 무효화한다. |
| API-03 POST /syncs | 현재 유효한 세 동의 ID를 모두 확인. 최초 조회나 실패 범위 재조회 접수. 신규 202 QUEUED, 동일 요청 200. 외부 비동기 작업 없이 짧은 DB 합성 조회 재생을 접수 트랜잭션에서 완료한다. |
| API-04 GET /syncs/{syncId} | 고객 소유 조회 그룹의 누적 결과. 원천·동의 변경은 성공 증빙을 무효화한다. 0건 성공 EMPTY와 미연결·실패·부분·미확인 구분. |
| API-05 GET /assets | 유효 동의·조회 근거가 있는 고객 계좌·보유종목·원화 그룹 및 합계. 미확인은 null. 현재 구성 점수는 #56에서 연동. |
| API-01 GET /entry | 검토 정책 활성화 시 세 동의와 필수 조회 완료 전 CONNECT, 완료 후 SETTINGS, 유효 API-11 확인 증빙이 있을 때 DASHBOARD/completed=true (#17/#18 검토안). |
| API-11 POST /onboarding/complete | 현재 유효 조회·설정·정기지출 및 분류 완료 근거를 대조하고 명시적 확인 증빙 저장. 미완료 409 SETUP_INCOMPLETE. 분석 시작은 #21/#54에서 별도 검증. |

모든 금융 조회는 JWT 고객 내부 ID로 소유권을 판단한다. 응답에 DB PK, 기관 원문, 계좌번호, 민감한 메모를 추가하지 않는다. 기존 합성 참조 ID를 계좌·보유종목 참조로 사용한다.

## 정책 제안 (FE·PM·BE 합의 필요)

실제 필수 동의 scope, 약관 버전·유효기간은 아직 팀 확정값이 아니다. 기존 합성 원천의 endpoint를 아래처럼 매핑한다. API-02의 승인 후보 범위는 BANK: ACCOUNT/TRANSACTION/LOAN, CARD: ACCOUNT/BILL/TRANSACTION, SECURITIES: ACCOUNT/TRANSACTION/HOLDING. 세 기관의 전체 필수 범위에 동의해야 조회 가능. 일부 승인만으로 필수 조회를 수행하지 않는다. API-02 active는 해당 승인 기록을 뜻하며 모든 필수 scope가 유효하다는 의미가 아니다. 부분 승인 이후에는 나머지 범위가 아닌 기관의 전체 필수 범위로 새 동의 및 새 키를 보내야 한다. 서비스 자체 약관의 동의 이력 및 보존 기간은 별도 합의 필요.

| 기관 | API-04 조회 식별자 | 원천 endpoint |
|---|---|---|
| BANK | BANK:ACCOUNT, BANK:SAVINGS, BANK:ACCOUNT_DETAIL | BANK-001, BANK-002, BANK-003 |
| BANK | BANK:TRANSACTION, BANK:LOAN, BANK:LOAN_DETAIL, BANK:LOAN_TRANSACTION, BANK:AUTO_TRANSFER | BANK-004, BANK-008, BANK-009, BANK-010, BANK-014 |
| CARD | CARD:BILL, CARD:BILL_DETAIL, CARD:TRANSACTION | CARD-004, CARD-005, WOORICARD |
| SECURITIES | SECURITIES:ACCOUNT, SECURITIES:ACCOUNT_DETAIL, SECURITIES:TRANSACTION, SECURITIES:HOLDING | SEC-001, SEC-002, SEC-003, SEC-004 |

API-05 scope는 원천 endpoint이며 API-03 재조회 식별자가 아니다. 재조회는 최신 부모 그룹에 대해 FAILED/PARTIAL/UNKNOWN만 선택한다. 원천 미연결은 신규 연결·최초 조회가 필요하다. 이전 성공이 여전히 동일 증빙이면 누적 유지한다. 성공 원천이나 동의가 바뀌면 새 최초 조회가 필요하다. 기존 미연결·실패를 재시도만으로 성공으로 꾸미지 않는다.

## REST 오류 및 재조회

- API-03 `SYNC_CONFLICT`(409): 최신이 아닌 재조회 부모 또는 이전 성공 범위의 원천 변경. 최신 본인 조회 그룹을 확인한 후 유효한 실패 범위만 재조회한다. 이전 성공 증빙이 무효화됐거나 최신 그룹 ID가 없으면 유효한 세 consentIds·새 멱등 키로 최초 조회를 시작한다(재조회 필드 생략).
- API-05 `SYNC_CONFLICT`(409): 자산 조회 중 원천 변경. 새 최초 조회의 완료를 확인한 다음 자산을 다시 읽는다.
- API-03/04/05/11 `CONSENT_REQUIRED`(409): 유효한 세 기관 동의 재확인. API-11 `SETUP_INCOMPLETE`(409): 필수 조회/설정 미완료. API-02/03 `IDEMPOTENCY_CONFLICT`(409): 원래 키와 본문 확인. 상세한 복구 UX는 [프론트 가이드](FRONTEND_GUIDE.md#step-2-금융정보-연결) 참조.

## 데이터 보존과 적용 경계

- #79가 머지한 시연 카드 미납 포함 관계 4건의 명시와 JPA 검증 5건을 그대로 보존한다. 기존 515행 합성 금융 원천은 수정하지 않는다. source_system, endpoint, 기준시점, 범위, 건수, 원천 FK/소유권을 검증하며 BANK-004의 과거 적금 거래는 겹치지 않는 기간만 합친다.
- `finance_access_request`는 별도 9컬럼 추가 제안. 동의·조회 그룹 식별자, 정규화 요청 지문, 멱등 키 해시, 동의 결과 또는 부모/루트·누적 조회 증빙을 저장한다. 원천 값·로그인 비밀·기관 원문은 넣지 않는다. 고객 행 잠금으로 동의·조회 작업을 직렬화한다. 장기 보존 및 삭제 정책은 팀 검토 필요.
- 기존 ERD 검토안 39/641에서 40개 테이블/650개 컬럼으로 변경 제안. 이전 기준선은 이전 커밋에 보존. 새 테이블의 초기 행은 0개. 기존 515행 및 독립 금융 기대값은 그대로 유지한다.
- 실제 DEV DB에 초기화/DDL/배포하지 않았다. 새 Entity는 Hibernate update 시 테이블 생성 가능하므로 #70·인프라 승인된 스키마 변경/백업·복구 확인 전 이 버전을 공유 WAS에서 기동하거나 머지하지 않는다.

## 후속 #17/#21 내부 연계
- `MockMydataService.requireVerifiedSync`: 인증된 고객의 작업 트랜잭션에서 고객 행 잠금, 최신 세 기관 동의 ID, 최신 조회 그룹의 15개 완료 증빙을 검사한다. 실패/만료/원천 변경은 완료로 인정하지 않는다. 합성 원천 기준시각은 실제 동의 검사 시각과 분리하며 결과는 REST/LLM에 직접 노출하지 않는다.
- `VerifiedTransactionReader`: 검증 그룹의 고객 소유 입출금·카드 사용·청구와 조회 증빙 FK를 대조하고 #4 TransactionSnapshotClassifier로 소비/현금흐름을 분리한다. 매칭 양쪽 소유권을 검증하고 조회 종료 시 동의·원천을 재검증한다. 조회 자체는 원천·분류·분석 세션을 수정하지 않는다.
- 조회 지문은 거래 원천의 금액·일시·원천 ID·취소/정정 등 금융 사실을 유지하되, 서비스 내부 분류/포함 여부·일정 연결·매칭은 분리한다. #17은 고객 분류와 내부 매칭의 변경을 같은 고객 잠금 아래 관리하고, 분석 버전·후보를 무효화해야 한다. 내부 분류 변경 때문에 기관 동의/조회 자체를 다시 요구하지 않는다.
- #17의 저장/확인 API와 #18 설정/완료 증빙은 별도 [최초 설정 검토안](ONBOARDING_IMPLEMENTATION.md)에 연결한다. #21 전체 금융 입력 및 분석 진입 검증은 별도다. 이 내부 자료 조회는 분석 완료나 승인/실행 허용을 뜻하지 않는다.

## 격리 검증

기본 비활성. 다음 값은 통합 테스트가 격리 DB에 한해서 사용하는 예시로서 팀 확정 정책이나 공유 DEV 설정이 아니다.

```properties
app.mydata.mock.enabled=true
app.mydata.mock.terms-version=demo-v1
app.mydata.mock.consent-validity-seconds=86400
app.mydata.mock.source-as-of=2026-11-25T12:00:00+09:00
```

### DEV 런타임 설정 (승인 후 적용)

`application.yml`에서 아래 환경변수를 모의 조회 정책 속성에 명시적으로 연결한다. 환경변수가 없으면 비활성 상태를 유지한다. 아래는 격리 테스트와 동일한 **정책 제안값**으로 실제 DEV에 적용된 값이 아니다.

| 환경변수 | 제안값 | 의미 |
| --- | --- | --- |
| `APP_MYDATA_MOCK_ENABLED` | `true` | 승인된 모의 데이터 조회 활성화(기본 false) |
| `APP_MYDATA_MOCK_TERMS_VERSION` | `demo-v1` | 시연용 약관 버전 식별자 |
| `APP_MYDATA_MOCK_CONSENT_VALIDITY_SECONDS` | `86400` | 동의 유효기간 24시간 |
| `APP_MYDATA_MOCK_SOURCE_AS_OF` | `2026-11-25T12:00:00+09:00` | 기존 합성 원천 기준시각; 실제 조회 시각 아님 |

#70 및 인프라 담당자가 승인한 WAS 런타임 주입 경로로만 설정한다. 테이블 추가·기존 데이터 보존·백업/복구·배포 순서 확인, PM/FE/BE 정책 합의, 실제 DEV 연동 검증이 선행되어야 한다. Docker 이미지·빌드 인자나 프론트 환경에 넣지 않는다. 현재 PR에서 DEV/인프라 설정을 변경하지 않았다.

승인된 실제 약관과 기준일을 확정하기 전 공유 환경에서 활성화하지 않는다. 누락/비활성 정책은 503으로 중단한다. 모의 자료의 실제 최신성은 주장하지 않으며 고정된 기준시점의 증빙만 허용한다.

JPA Seed CI에서 격리 PostgreSQL 17에 원천 515행 적재 후 `MockMydataPostgresIntegrationTest`를 실행한다. P01/P03 정상, P02 미보유, P04 미연결, P05 부분 실패, 동일 키 충돌, 다른 고객 요청, 실패 범위만 재조회, 성공 원천 변경, 철회 및 완료 차단을 검사한다. 테스트에서 변경하는 원천 행은 롤백하며 이후 원본 검증을 재실행한다. 계좌·대출 목록과 상세의 조회 근거를 함께 확인하여 목록 무효화 시 상세가 성공이어도 해당 합계는 null로 유지한다. 동의 만료 및 타 고객 재조회 그룹 접근 차단도 검증한다. API-05 합계에 대한 독립 금융 검산은 #56/#58에서 확인한다. 기존 T01~T05 단위 테스트는 일반 CI에서 실행하고, 격리 테스트에서 실제 합성 원천의 #4 분류 연계 및 분류 메타데이터 변경 시 조회 증빙 유지, 실제 거래 금액 변경 시 무효화를 확인한다. API-02 부분 승인 차단과 전체 범위 재동의를 추가한다(총 7개 통합 테스트). M01~M03 및 전체 분석 마스킹·세션 검증은 #24/#21/#68에서 확인하며 이 PR에서 실제 모델을 호출하지 않는다.
