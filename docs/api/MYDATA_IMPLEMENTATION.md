# #16 세 기관 모의 연결·조회·자산 조회 — 구현 검토안

> 근거: [API 계약](openapi.yaml), [팀 합의 필요 항목](DECISIONS.md), [ERD 저장 계약](../erd/v2.1/STORAGE_CONTRACT.md), 12/01 최종 기획안 F02~F09 및 단계별 기능 명세. **검토안이며 정책·스키마 승인이 아니다.** 실제 마이데이터 기관에 접속하지 않는다.

## API 구현 및 연결

| API | 동작 |
|---|---|
| API-02 POST /consents | 고객 JWT, 멱등 키, 기관·범위·약관·동의 여부 검증. 최신 연결과 불변 접수 기록을 원자적으로 저장. 같은 키/본문은 원래 결과, 다른 본문은 409. 거절/철회는 기존 조회 권한을 무효화한다. |
| API-03 POST /syncs | 현재 유효한 세 동의 ID를 모두 확인. 최초 조회나 실패 범위 재조회 접수. 신규 202 QUEUED, 동일 요청 200. 외부 비동기 작업 없이 짧은 DB 합성 조회 재생을 접수 트랜잭션에서 완료한다. |
| API-04 GET /syncs/{syncId} | 고객 소유 조회 그룹의 누적 결과. 원천·동의 변경은 성공 증빙을 무효화한다. 0건 성공 EMPTY와 미연결·실패·부분·미확인 구분. |
| API-05 GET /assets | 유효 동의·조회 근거가 있는 고객 계좌·보유종목·원화 그룹 및 합계. 미확인은 null. 현재 구성 점수는 #56에서 연동. |
| API-01 GET /entry | 검토 정책 활성화 시 세 동의와 필수 조회 완료 전 CONNECT, 완료 후 SETTINGS/completed=false. |
| API-11 POST /onboarding/complete | 조회 근거 검증 구현. #17/#18의 설정 및 정기지출 완료 근거가 준비되기 전 409 SETUP_INCOMPLETE. 대시보드·분석 허용 미구현. |

모든 금융 조회는 JWT 고객 내부 ID로 소유권을 판단한다. 응답에 DB PK, 기관 원문, 계좌번호, 민감한 메모를 추가하지 않는다. 기존 합성 참조 ID를 계좌·보유종목 참조로 사용한다.

## 정책 제안 (FE·PM·BE 합의 필요)

실제 필수 동의 scope, 약관 버전·유효기간은 아직 팀 확정값이 아니다. 기존 합성 원천의 endpoint를 아래처럼 매핑한다. API-02의 승인 후보 범위는 BANK: ACCOUNT/TRANSACTION/LOAN, CARD: ACCOUNT/BILL/TRANSACTION, SECURITIES: ACCOUNT/TRANSACTION/HOLDING. 세 기관의 전체 필수 범위에 동의해야 조회 가능. 일부 승인만으로 필수 조회를 수행하지 않는다. 서비스 자체 약관의 동의 이력 및 보존 기간은 별도 합의 필요.

| 기관 | API-04 조회 식별자 | 원천 endpoint |
|---|---|---|
| BANK | BANK:ACCOUNT, BANK:SAVINGS, BANK:ACCOUNT_DETAIL | BANK-001, BANK-002, BANK-003 |
| BANK | BANK:TRANSACTION, BANK:LOAN, BANK:LOAN_DETAIL, BANK:LOAN_TRANSACTION, BANK:AUTO_TRANSFER | BANK-004, BANK-008, BANK-009, BANK-010, BANK-014 |
| CARD | CARD:BILL, CARD:BILL_DETAIL, CARD:TRANSACTION | CARD-004, CARD-005, WOORICARD |
| SECURITIES | SECURITIES:ACCOUNT, SECURITIES:ACCOUNT_DETAIL, SECURITIES:TRANSACTION, SECURITIES:HOLDING | SEC-001, SEC-002, SEC-003, SEC-004 |

API-05 scope는 원천 endpoint이며 API-03 재조회 식별자가 아니다. 재조회는 최신 부모 그룹에 대해 FAILED/PARTIAL/UNKNOWN만 선택한다. 원천 미연결은 신규 연결·최초 조회가 필요하다. 이전 성공이 여전히 동일 증빙이면 누적 유지한다. 성공 원천이나 동의가 바뀌면 새 최초 조회가 필요하다. 기존 미연결·실패를 재시도만으로 성공으로 꾸미지 않는다.

## 데이터 보존과 적용 경계

- 기존 515행 합성 금융 원천은 수정하지 않는다. source_system, endpoint, 기준시점, 범위, 건수, 원천 FK/소유권을 검증하며 BANK-004의 과거 적금 거래는 겹치지 않는 기간만 합친다.
- `finance_access_request`는 별도 9컬럼 추가 제안. 동의·조회 그룹 식별자, 정규화 요청 지문, 멱등 키 해시, 동의 결과 또는 부모/루트·누적 조회 증빙을 저장한다. 원천 값·로그인 비밀·기관 원문은 넣지 않는다. 고객 행 잠금으로 동의·조회 작업을 직렬화한다. 장기 보존 및 삭제 정책은 팀 검토 필요.
- 기존 ERD 검토안 39/641에서 40개 테이블/650개 컬럼으로 변경 제안. 이전 기준선은 이전 커밋에 보존. 새 테이블의 초기 행은 0개. 기존 515행 및 독립 금융 기대값은 그대로 유지한다.
- 실제 DEV DB에 초기화/DDL/배포하지 않았다. 새 Entity는 Hibernate update 시 테이블 생성 가능하므로 #70·인프라 승인된 스키마 변경/백업·복구 확인 전 이 버전을 공유 WAS에서 기동하거나 머지하지 않는다.

## 격리 검증

기본 비활성. 다음 값은 통합 테스트가 격리 DB에 한해서 사용하는 예시로서 팀 확정 정책이나 공유 DEV 설정이 아니다.

```properties
app.mydata.mock.enabled=true
app.mydata.mock.terms-version=demo-v1
app.mydata.mock.consent-validity-seconds=86400
app.mydata.mock.source-as-of=2026-11-25T12:00:00+09:00
```

승인된 실제 약관과 기준일을 확정하기 전 공유 환경에서 활성화하지 않는다. 누락/비활성 정책은 503으로 중단한다. 모의 자료의 실제 최신성은 주장하지 않으며 고정된 기준시점의 증빙만 허용한다.

JPA Seed CI에서 격리 PostgreSQL 17에 원천 515행 적재 후 `MockMydataPostgresIntegrationTest`를 실행한다. P01/P03 정상, P02 미보유, P04 미연결, P05 부분 실패, 동일 키 충돌, 다른 고객 요청, 실패 범위만 재조회, 성공 원천 변경, 철회 및 완료 차단을 검사한다. 테스트에서 변경하는 원천 행은 롤백하며 이후 원본 검증을 재실행한다. 계좌·대출 목록과 상세의 조회 근거를 함께 확인하여 목록 무효화 시 상세가 성공이어도 해당 합계는 null로 유지한다. 동의 만료 및 타 고객 재조회 그룹 접근 차단도 검증한다. API-05 합계에 대한 독립 금융 검산은 #56/#58에서 확인한다. 거래 분류 T01~T05/M01~M03은 기존 #4 구현과 후속 #17/#24 입력 조립의 검증 범위이며 이 PR에서 신규 실행했다고 표시하지 않는다.
