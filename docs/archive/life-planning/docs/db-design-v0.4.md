# WON Life Planning DB 설계서 v0.4

> 작성: 박은비 · 2026-11-24 · 기준 스키마: [`V1__init.sql`](../src/main/resources/db/migration/V1__init.sql) (#8)  
> 관련 문서: [AI 대안 비교 (LLM·임베딩)](ai-llm-embedding-comparison.md)

## 이 문서 읽는 법

WON Life Planning DB는 PostgreSQL 하나에 테이블 26개이고, 서비스 흐름 순서대로 9개 기능으로 나뉩니다. 각 기능 장에는 ERD 그림, 테이블별 설명, 테이블끼리의 연결, 그렇게 설계한 이유가 순서대로 나옵니다.

### ERD 기호 읽기

| 기호 | 뜻 | 쉬운 말 |
| --- | --- | --- |
| 상자 하나 | 테이블 | 엑셀 시트 한 장. 맨 위가 테이블 이름, 아래 줄이 컬럼(칸) |
| PK (Primary Key) | 기본 키 | 한 줄을 딱 하나로 구별하는 번호. 주민번호 같은 것 |
| FK (Foreign Key) | 외래 키 | 다른 테이블의 PK를 가리키는 칸. "이 자산의 주인은 users의 3번" |
| UK (Unique Key) | 중복 금지 | 같은 값이 두 번 들어갈 수 없는 칸 (예: 이메일) |
| 선 위의 글자 | 연결에 쓰는 FK 컬럼 | user\_id라고 적혀 있으면 user\_id 칸으로 이어진다는 뜻 |
| 세 갈래 발(까마귀발) | 여러 개(N) | 회원 1명에게 자산이 여러 개 |
| 세로줄 두 개 | 반드시 1개 | 자산은 꼭 회원 1명에게 속함 |
| 동그라미 | 없어도 됨(0) | 상품에 연결되지 않은 자산도 있음 |
| 작은 상자 (id만 있음) | 다른 장의 테이블 | 그 장에서 설명하고, 여기서는 연결만 보여 줌 |

예를 들어 users와 assets 사이 선이 users 쪽은 세로줄 두 개, assets 쪽은 동그라미+세 갈래면 "회원 1명은 자산을 0개 이상 가진다"로 읽습니다.

### 전체 구조 한눈에

| 순서 | 기능 | 테이블 수 | 한 줄 요약 |
| --- | --- | --- | --- |
| 01 | 회원·로그인 | 3 | 누가 쓰는지 |
| 02 | 마이데이터 | 2 | 어디서 데이터를 가져올 수 있는지 |
| 03 | 내 재무 정보 | 5 | 지금 가진 돈과 쓰는 돈 |
| 04 | 목표·긴급 지출 | 2 | 앞으로 필요한 돈 |
| 05 | 분석·진단 | 4 | 얼마가, 언제 부족한지 |
| 06 | 대안·실행 계획 | 3 | 어떻게 메울지, 고객이 고른 계획 |
| 07 | 상품 연결 | 3 | 계획에 맞는 금융상품과 가입 페이지 이동 |
| 08 | PB 상담·기록 | 2 | 전문가 상담 신청과 열람 기록 |
| 09 | AI·RAG | 2 | AI가 설명할 때 참고하는 문서 |

데이터는 01 → 09 순서로 흘러갑니다. 회원이 마이데이터로 재무 정보를 불러오고(01\~03), 목표를 넣으면(04) 규칙 엔진이 부족액을 계산하고(05), 대안을 만들어 고객이 고르면(06) 상품 연결이나 PB 상담으로 이어집니다(07\~08). AI는 그 과정의 설명을 맡습니다(09).

### 설계 원칙 5가지

1. **금액은 원 단위 정수(BIGINT)**: 소수점 오차가 없어야 금융 계산이 맞습니다.
2. **계산은 규칙 엔진, AI는 설명만**: 부족액 같은 숫자는 Java 코드가 계산해 숫자 칸에 넣고, AI는 ai\_summary 같은 글 칸만 씁니다. AI가 숫자를 지어내지 않게 하려는 것입니다.
3. **분석 결과는 고치지 않고 회차로 쌓기**: 조건이 바뀌면 새 회차를 만들어서 예전 결과를 그대로 다시 볼 수 있습니다.
4. **데이터 출처와 확실성 표시**: source 칸(마이데이터/모의/직접 입력)과 data\_status 칸(확정/추정/가정)으로 화면에서 구분해 보여 줍니다.
5. **외부 구조는 그대로 따르기**: 상품은 금감원 API 필드명을, 벡터 저장소는 Spring AI 기본 구조를 그대로 써서 연동 코드가 단순합니다.

## 01 회원·로그인 (테이블 3개)

**한 줄 설명**: 서비스를 쓰는 사람과 그 사람의 기본 정보·동의를 저장합니다. 모든 테이블이 결국 users를 가리킵니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| users | 회원 1명 = 1줄 | email, name, birth\_year, role(USER/PB/ADMIN), onboarding\_completed\_at |
| user\_profiles | 투자 성향·은퇴 예정 시점 같은 "그 외 정보" | risk\_profile, retirement\_planned\_date, job\_type |
| user\_consents | 약관·개인정보·마케팅 동의 이력 | consent\_type, version, agreed |

**연결 읽기**

- users 1명 : user\_profiles 0\~1줄 (1:1). 그 외 정보를 아직 안 넣은 회원도 있습니다.
- users 1명 : user\_consents 여러 줄. 약관이 바뀔 때마다 새 동의가 쌓입니다.

**왜 이렇게 설계했나**

- **최소 수집**: 생년월일 대신 출생연도만 저장합니다. 나이 계산에는 그것으로 충분합니다.
- **user\_profiles를 따로 둠**: 투자 성향은 금융 판단에 쓰는 민감한 정보라 로그인용 기본정보와 분리했습니다. 입력하는 화면도 따로입니다.
- **동의는 덮어쓰지 않고 쌓음**: 개인정보보호법상 "언제, 어느 버전에 동의했는지" 기록이 필요합니다.
- **onboarding\_completed\_at**: 비어 있으면 초기 설정 화면으로, 값이 있으면 대시보드로 보냅니다. 칸 하나로 첫 이용자와 기존 이용자를 구분합니다.
- **탈퇴는 deleted\_at (소프트 삭제)**: 줄을 지우면 그 회원의 분석 기록이 다 깨져서, 탈퇴 시각만 표시합니다.

**ERD 01 회원·로그인**

![ERD 01 회원·로그인](images/erd/01-member.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 01. 회원·로그인 (테이블 3개)
---
erDiagram
    users ||--o| user_profiles : "user_id"
    users ||--o{ user_consents : "user_id"
    %% [MVP] 회원 (P01 우리WON뱅킹 로그인 사용자)
    users {
        bigint id PK
        varchar email UK
        varchar password_hash "은행 연동 로그인이면 NULL"
        varchar name
        smallint birth_year "최소 수집: 출생연도만"
        varchar role
        timestamptz onboarding_completed_at "초기 설정 완료 시각. NULL 이면 P03~ 초기 설정으로, 있으면 P05 대시보드로"
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at "탈퇴(소프트 삭제)"
    }
    %% [MVP] 그 외 정보 (P04) - 회원과 1:1
    user_profiles {
        bigint user_id PK, FK
        varchar job_type
        varchar risk_profile "투자 성향"
        date risk_assessed_at "투자 성향 진단일"
        date retirement_planned_date "은퇴 예정 시점"
        timestamptz updated_at
    }
    %% [MVP] 서비스 약관·개인정보 동의 이력
    user_consents {
        bigint id PK
        bigint user_id FK
        varchar consent_type
        varchar version
        bool agreed
        timestamptz created_at
    }
```

</details>

## 02 마이데이터 (테이블 2개)

**한 줄 설명**: 고객이 어느 금융기관의 어떤 정보를 가져오는 데 동의했는지, 그리고 실제로 언제 불러왔는지 저장합니다. 지금은 모의(가짜) 마이데이터로 시작합니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| mydata\_consents | 전송요구 동의 (기관·범위·종료일) | org\_code, scope(예금·대출·카드 등), status, expires\_at, is\_mock |
| mydata\_sync\_logs | 불러오기·갱신 이력 | trigger\_type(최초/갱신/예약), status(성공/부분/실패), record\_count, synced\_at |

**연결 읽기**

- users 1명 : mydata\_consents 여러 줄. 기관 × 범위마다 한 줄입니다 (예: A은행-예금, A은행-대출).
- mydata\_consents 1개 : mydata\_sync\_logs 여러 줄. 같은 동의로 여러 번 불러옵니다.

**왜 이렇게 설계했나**

- **마이데이터 표준 구조를 따름**: 실제 마이데이터도 "어느 기관의 어떤 범위를, 언제까지" 전송요구하는 방식이라 그대로 칸으로 만들었습니다.
- **is\_mock 칸**: 실제 연동은 사업자 인가가 필요해 모의로 시작합니다. 나중에 실제로 바꿔도 테이블은 그대로입니다.
- **불러오기 이력을 따로 둠**: "데이터가 최신인가" 화면에서 마지막 불러온 시각과 실패 여부를 보여 주려고 쌓아 둡니다.

**ERD 02 마이데이터**

![ERD 02 마이데이터](images/erd/02-mydata.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 02. 마이데이터 (테이블 2개)
---
erDiagram
    mydata_consents |o--o{ mydata_sync_logs : "consent_id"
    users ||--o{ mydata_consents : "user_id"
    users ||--o{ mydata_sync_logs : "user_id"
    %% [MVP] 마이데이터 전송요구 동의 (P02: 기존 동의·범위 확인, 필요 시 추가 동의)
    mydata_consents {
        bigint id PK
        bigint user_id FK, UK
        varchar org_code UK "정보제공기관 코드 (모의: 'MOCK_BANK')"
        varchar org_name
        varchar scope UK "전송요구 범위"
        varchar status
        timestamptz agreed_at
        timestamptz expires_at "전송요구 종료 시점"
        bool is_mock "실제/모의 마이데이터 미정 → 모의로 시작"
    }
    %% [MVP] 마이데이터 불러오기·갱신 이력 (P03 최초 불러오기, P08 최신성 점검·갱신)
    mydata_sync_logs {
        bigint id PK
        bigint user_id FK
        bigint consent_id FK
        varchar trigger_type
        varchar status
        int record_count
        varchar error_message
        timestamptz synced_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    users {
        bigint id PK
    }
```

</details>

## 03 내 재무 정보 (테이블 5개)

**한 줄 설명**: 고객의 "지금 상황"입니다. 가진 돈(자산), 갚을 돈(부채), 들어오고 나가는 돈(거래·정기 수입지출)을 저장합니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| assets | 자산 (마이데이터 계좌 + 직접 입력한 미연결 자산) | asset\_type, balance, principal, opened\_on, maturity\_date, source |
| debts | 부채 | balance, interest\_rate, monthly\_payment, repay\_method |
| categories | 수입·지출 분류표 (식비 > 외식 같은 2단계) | parent\_id, flow\_type, is\_fixed |
| transactions | 거래 내역 한 건 한 건 | tx\_type, amount, tx\_at, category\_id |
| cashflow\_plans | 정기 수입·지출 + 앞으로의 소득 변화 | amount, cycle(매월/매년/1회), start\_date, end\_date, plan\_source, data\_status |

**연결 읽기**

- users 1명 : assets·debts·transactions·cashflow\_plans 각각 여러 줄.
- assets 1개 : transactions 여러 줄. 어느 계좌에서 일어난 거래인지 연결합니다.
- categories 1개 : transactions·cashflow\_plans 여러 줄. categories는 자기 자신을 가리켜(parent\_id) 대분류·소분류 트리를 만듭니다.
- assets·debts → products (07장)는 없어도 됩니다. 우리 상품 목록에 있는 상품일 때만 연결합니다.

**왜 이렇게 설계했나**

- **source 칸 하나로 출처 구분**: MYDATA(실제) / MYDATA\_MOCK(모의) / MANUAL(직접 입력). 마이데이터에 없는 "미연결 자산"을 테이블을 따로 만들지 않고 같은 곳에 둡니다.
- **자산에 가입일·원금을 둠**: 대안에서 "예금 중도해지"를 제안할 때 손실액을 규칙 엔진이 계산해야 하기 때문입니다.
- **부채를 자산과 분리**: 금리·상환 방식·납입일처럼 자산에 없는 정보가 많고, 마이데이터도 대출을 별도 범위로 줍니다.
- **분류표에 is\_fixed(고정 지출)**: 월세처럼 못 줄이는 지출은 "지출 줄이기" 코칭에서 빼야 합니다. 글자로만 저장하면 오타·중복이 생깁니다.
- **거래 내역과 정기 계획을 분리**: 과거 1년 거래에서 반복 항목을 뽑아(DERIVED) 미래 계산에 쓰고, 고객이 "3년 뒤 연봉 인상" 같은 변화를 직접 넣을 수도 있습니다(USER\_FORECAST).

**ERD 03 내 재무 정보**

![ERD 03 내 재무 정보](images/erd/03-finance.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 03. 내 재무 정보 (테이블 5개)
---
erDiagram
    users ||--o{ assets : "user_id"
    products |o--o{ assets : "product_id"
    categories |o--o{ categories : "parent_id"
    users ||--o{ debts : "user_id"
    products |o--o{ debts : "product_id"
    users ||--o{ transactions : "user_id"
    assets |o--o{ transactions : "asset_id"
    categories |o--o{ transactions : "category_id"
    users ||--o{ cashflow_plans : "user_id"
    categories |o--o{ cashflow_plans : "category_id"
    %% [MVP] 자산 (마이데이터 계좌 + 직접 입력한 미연결 자산)
    assets {
        bigint id PK
        bigint user_id FK
        bigint product_id FK "상품 마스터에 있으면 연결 → 해지 규칙 조회"
        varchar asset_type
        varchar name
        varchar institution
        bytea account_no_enc "계좌번호 암호화 저장"
        varchar account_no_mask
        bigint balance "현재 평가액"
        bigint principal "납입 원금 (원금 손실 계산용)"
        numeric interest_rate
        bigint monthly_deposit
        date opened_on "가입일 (중도해지 이율 계산)"
        date maturity_date
        varchar source "MANUAL = 미연결 자산"
        timestamptz synced_at "마이데이터 마지막 동기화 시각 (P08 최신성 판단)"
        date basis_date "데이터 기준일"
        timestamptz created_at
        timestamptz updated_at
    }
    %% [MVP] 부채
    debts {
        bigint id PK
        bigint user_id FK
        bigint product_id FK
        varchar debt_type
        varchar name
        varchar institution
        bigint principal
        bigint balance
        numeric interest_rate
        bigint monthly_payment
        varchar repay_method
        smallint payment_day
        date maturity_date
        varchar source
        timestamptz synced_at
        date basis_date
        timestamptz created_at
        timestamptz updated_at
    }
    %% [MVP] 수입/지출 카테고리 (2단계 트리)
    categories {
        bigint id PK
        bigint parent_id FK
        varchar name
        varchar flow_type
        bool is_fixed "고정 지출이면 코칭(지출 줄이기) 대상 제외"
        smallint sort_order
    }
    %% [MVP] 거래 내역 (마이데이터 수입·지출. 과거 1년치로 미래 현금흐름 추정)
    transactions {
        bigint id PK
        bigint user_id FK
        bigint asset_id FK
        bigint category_id FK
        varchar tx_type
        bigint amount
        varchar merchant
        varchar memo
        timestamptz tx_at
        varchar source
        timestamptz created_at
    }
    %% [MVP] 정기 수입·지출 계획 (급여·월세·보험료 + P04 향후 소득 변화)
    cashflow_plans {
        bigint id PK
        bigint user_id FK
        bigint category_id FK
        varchar flow_type
        varchar name
        bigint amount
        varchar cycle
        smallint day_of_month
        date start_date
        date end_date "은퇴 등으로 끝나는 날"
        varchar plan_source "USER_FORECAST = 향후 소득 변화"
        varchar data_status
        timestamptz created_at
        timestamptz updated_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    users {
        bigint id PK
    }
    products {
        bigint id PK
    }
```

</details>

## 04 목표·긴급 지출 (테이블 2개)

**한 줄 설명**: "앞으로 필요한 돈"입니다. 계획해 둔 목표(결혼·집·여행)와 갑자기 생긴 긴급 지출을 저장합니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| life\_goals | 단기·장기 목표 | goal\_term(단기/장기), goal\_type, target\_amount, target\_date, is\_recurring, importance(1\~5), status |
| emergency\_expenses | 긴급 지출 (일회성) | amount, due\_date, purpose, overlap\_plan\_id, status(작성중/중복/승인/취소), approved\_at |

**연결 읽기**

- users 1명 : life\_goals·emergency\_expenses 각각 여러 줄.
- emergency\_expenses → cashflow\_plans (03장)는 없어도 됩니다. 이미 계획된 지출과 겹치면 그 항목을 가리킵니다.
- emergency\_expenses → categories (03장): 어떤 종류의 지출인지.

**왜 이렇게 설계했나**

- **목표가 서비스의 기준점**: "목표 대비 얼마가 부족한가"를 진단하려면 목표 금액과 시점이 꼭 있어야 합니다.
- **반복 목표와 중요도**: 매년 여행처럼 반복되는 목표를 한 줄로 표현하고, 중요도는 대안 순위를 정할 때 씁니다.
- **긴급 지출을 목표와 분리**: 긴급 지출은 "기존 예정 지출과 겹치는지 확인 → 고객 승인 후 분석 반영"이라는 단계가 따로 있어 상태 칸이 다릅니다.
- **승인 없이는 반영 안 됨**: status가 승인(APPROVED)이면 approved\_at이 반드시 있어야 한다는 규칙을 DB가 직접 검사합니다.

**ERD 04 목표·긴급 지출**

![ERD 04 목표·긴급 지출](images/erd/04-goals.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 04. 목표·긴급 지출 (테이블 2개)
---
erDiagram
    users ||--o{ emergency_expenses : "user_id"
    categories |o--o{ emergency_expenses : "category_id"
    cashflow_plans |o--o{ emergency_expenses : "overlap_plan_id"
    users ||--o{ life_goals : "user_id"
    %% [MVP] 단기·장기 목표 = 미래 지출 목표 (P04, P06)
    life_goals {
        bigint id PK
        bigint user_id FK
        varchar goal_term "단기 / 장기"
        varchar goal_type
        varchar title
        bigint target_amount
        date target_date "필요 시점 (반복이면 첫 회)"
        bool is_recurring "매년 여행처럼 반복되는 목표"
        varchar recur_cycle
        date recur_end_date
        smallint importance "중요도 (5 가장 중요)"
        varchar status
        timestamptz created_at
        timestamptz updated_at
    }
    %% [MVP] 긴급 지출 (P07) - 초기 설정 완료 사용자만, 일회성
    emergency_expenses {
        bigint id PK
        bigint user_id FK
        bigint amount
        date due_date "지출 예정일"
        varchar purpose "용도"
        bigint category_id FK
        bigint overlap_plan_id FK "기존 예정 지출과 겹친다고 판단된 항목"
        varchar status
        timestamptz approved_at "고객이 분석 반영을 승인한 시각"
        timestamptz created_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    users {
        bigint id PK
    }
    categories {
        bigint id PK
    }
    cashflow_plans {
        bigint id PK
    }
```

</details>

## 05 분석·진단 (테이블 4개)

**한 줄 설명**: 지금 상황(03)과 목표(04)를 넣으면 규칙 엔진이 "언제, 얼마가 부족한지" 계산합니다. 분석 1번이 analysis\_runs 1줄이고, 나머지 3개는 그 분석의 상세 결과입니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| analysis\_runs | 분석 1회 = 1줄 (조건 + 결과 요약 + 버전) | version\_no, history\_months, forecast\_start/end, min\_cash\_keep, input\_snapshot, has\_shortage, first\_shortage\_date, max\_shortage\_amount, ai\_summary |
| analysis\_run\_assets | 이번 분석에 쓴 자산 / 고객이 뺀 자산 | is\_usable, balance\_at\_run |
| analysis\_goal\_results | 목표별 진단 | required\_amount, available\_amount, shortage\_amount, achievable |
| cashflow\_projections | 날짜별 예상 잔액 (그래프용) | proj\_date, inflow, outflow, expected\_balance, is\_shortage |

**연결 읽기**

- users 1명 : analysis\_runs 여러 줄 (회차 1, 2, 3 …).
- analysis\_runs 1개 : 나머지 3개 테이블 여러 줄. 분석을 지우면 딸린 결과도 함께 지워집니다.
- analysis\_runs → analysis\_runs (parent\_run\_id): 재분석이면 원래 회차를 가리킵니다.
- analysis\_runs → emergency\_expenses (04장): 긴급 지출 때문에 다시 한 분석이면 연결합니다.
- analysis\_goal\_results → life\_goals, analysis\_run\_assets → assets: 어느 목표·자산에 대한 결과인지.

**왜 이렇게 설계했나**

- **한 번 저장하면 수정 안 함**: 조건이 바뀌면 새 회차를 만듭니다. 그래서 "지난달 분석"을 그대로 다시 보고, 보고서도 같은 내용으로 다시 만들 수 있습니다.
- **스냅샷 (input\_snapshot, goal\_snapshot, balance\_at\_run)**: 분석 당시 값을 복사해 둡니다. 나중에 자산·목표를 고쳐도 예전 결과가 바뀌지 않습니다.
- **숫자는 숫자 칸, AI는 글 칸**: 부족액·부족 시점은 규칙 엔진이 계산해 숫자 칸에, AI 설명은 ai\_summary에만 넣습니다. verify\_status로 금액·일정·규정을 한 번 더 검사합니다.
- **뺀 자산을 테이블로 둠**: 고객이 "이 자산은 건드리지 마세요"라고 하면 대안에 쓰면 안 됩니다. 테이블이면 SQL로 바로 걸러낼 수 있습니다.
- **분석 기간 기본값 12개월**: 1년이면 명절·연말정산처럼 1년에 한 번 생기는 지출이 다 들어갑니다 (팀 확정 전).

**ERD 05 분석·진단**

![ERD 05 분석·진단](images/erd/05-analysis.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 05. 분석·진단 (테이블 4개)
---
erDiagram
    analysis_runs ||--o{ analysis_run_assets : "run_id"
    assets ||--o{ analysis_run_assets : "asset_id"
    users ||--o{ analysis_runs : "user_id"
    analysis_runs |o--o{ analysis_runs : "parent_run_id"
    emergency_expenses |o--o{ analysis_runs : "emergency_expense_id"
    analysis_runs ||--o{ analysis_goal_results : "run_id"
    life_goals ||--o{ analysis_goal_results : "goal_id"
    analysis_runs ||--o{ cashflow_projections : "run_id"
    %% [MVP] 분석 1회 = 1행 (P09 조건 + P10 결과 요약 + P18 버전)
    analysis_runs {
        bigint id PK
        bigint user_id FK, UK
        int version_no UK "사용자별 분석 회차 1, 2, 3 ..."
        bigint parent_run_id FK "재분석이면 원래 회차"
        varchar trigger_type
        bigint emergency_expense_id FK
        smallint history_months "과거 데이터 기간 (1년 기준, 미확정)"
        date forecast_start "미래 전망 시작일"
        date forecast_end "미래 전망 종료일"
        bigint min_cash_keep "유지 현금"
        jsonb assumptions "{'inflation':2.0,'returnRate':3.0} 가정값"
        jsonb input_snapshot "분석 당시 자산·부채·수입·지출·목표 요약 (원본이 바뀌어도 재현)"
        timestamptz data_basis_at "사용한 데이터의 기준 시각 (P08 최신성)"
        varchar engine_version "규칙 엔진 버전"
        varchar status
        bool has_shortage
        date first_shortage_date "최초 부족 시점"
        bigint max_shortage_amount "최대 부족액"
        text ai_summary "LLM 설명 (숫자는 위 컬럼이 원본)"
        varchar verify_status "금액·일정·규정 재검사"
        jsonb verify_detail
        timestamptz created_at
        timestamptz completed_at
    }
    %% [MVP] 분석에 사용/제외한 자산 (P09 제외 자산 → 대안에 사용 불가)
    analysis_run_assets {
        bigint run_id PK, FK
        bigint asset_id PK, FK
        bool is_usable "TRUE 사용 가능 / FALSE 고객이 제외"
        bigint balance_at_run "분석 시점 잔액 스냅샷"
    }
    %% [MVP] 목표별 진단 결과 (P10 현재 정보 ↔ 미래 목표 간극)
    analysis_goal_results {
        bigint run_id PK, FK
        bigint goal_id PK, FK
        bigint required_amount "필요 금액 (물가 반영)"
        bigint available_amount "필요 시점 예상 가용 금액"
        bigint shortage_amount "부족액 (0 이면 달성 가능)"
        bool achievable
        jsonb goal_snapshot "분석 당시 목표 금액·시점·중요도"
    }
    %% [MVP] 날짜별 예상 잔액 (P10 현금흐름 그래프)
    cashflow_projections {
        bigint id PK
        bigint run_id FK, UK
        date proj_date UK
        bigint inflow
        bigint outflow
        bigint expected_balance
        bool is_shortage "expected_balance < min_cash_keep"
        varchar data_status
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    assets {
        bigint id PK
    }
    users {
        bigint id PK
    }
    emergency_expenses {
        bigint id PK
    }
    life_goals {
        bigint id PK
    }
```

</details>

## 06 대안·실행 계획 (테이블 3개)

**한 줄 설명**: 부족한 돈을 어떻게 메울지 여러 대안을 만들고, 고객이 하나를 골라 금액·시점을 고쳐 실행 계획으로 저장합니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| alternatives | 대안 1개 = 1줄 | alt\_group(현상유지/코칭/자금 마련/자산 운용), secured\_amount, expected\_cost, meets\_deadline, rank\_no, rationale, is\_selected |
| alternative\_items | 대안을 이루는 구체적 수단 (최대 3개) | item\_type(지출 줄이기/목표 조정/해지/매도/대출/갈아타기), amount, cost, asset\_id, product\_id |
| action\_plans | 고객이 고른 대안을 수정·재계산해 저장한 계획 | user\_modifications, recalc\_result, final\_shortage, status |

**연결 읽기**

- analysis\_runs (05장) 1개 : alternatives 여러 줄. 한 분석에 대안이 여러 개입니다.
- alternatives 1개 : alternative\_items 1\~3줄. 예: "예금 해지 + 외식비 월 10만 원 줄이기"는 수단 2개.
- alternative\_items는 수단에 따라 categories(줄일 지출), life\_goals(조정할 목표), assets(해지할 자산), products(대출·갈아탈 상품) 중 하나를 가리킵니다.
- action\_plans는 어느 회원의, 어느 분석의, 어느 대안을 골랐는지 세 가지를 가리킵니다.

**왜 이렇게 설계했나**

- **현상 유지도 대안 한 줄**: "아무것도 안 하면 어떻게 되나"를 다른 대안과 나란히 비교해 보여 주려고 같은 테이블에 넣습니다.
- **대안과 수단을 분리**: 수단마다 해지할 자산이나 대출 상품을 연결해야 07장 상품 연결로 이어집니다. 같은 자산을 한 대안에서 두 번 쓰는 것도 DB가 막습니다.
- **대안 ≠ 계획**: 대안은 엔진이 제안한 것, 계획은 고객이 금액·시점을 바꿔 확정한 것입니다. 원래 제안을 덮어쓰지 않으려고 나눠습니다.
- **DB가 지키는 규칙 2개**: 분석 1회당 선택된 대안은 1개, 회원당 진행 중인 계획도 1개만 허용합니다. 대시보드에는 그 계획 하나가 나옵니다.

**ERD 06 대안·실행 계획**

![ERD 06 대안·실행 계획](images/erd/06-alternatives.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 06. 대안·실행 계획 (테이블 3개)
---
erDiagram
    analysis_runs ||--o{ alternatives : "run_id"
    alternatives ||--o{ alternative_items : "alternative_id"
    categories |o--o{ alternative_items : "category_id"
    life_goals |o--o{ alternative_items : "goal_id"
    assets |o--o{ alternative_items : "asset_id"
    products |o--o{ alternative_items : "product_id"
    users ||--o{ action_plans : "user_id"
    analysis_runs ||--o{ action_plans : "run_id"
    alternatives ||--o{ action_plans : "alternative_id"
    %% [MVP] 대안 1개 = 1행
    alternatives {
        bigint id PK
        bigint run_id FK
        varchar alt_group "현상 유지 / 생활·목표 조정 코칭 / 자금 마련 / 자산 운용"
        varchar alt_type "TAX_SAVING 절세 코칭은 후순위"
        varchar title
        bigint secured_amount "확보(또는 절감) 금액"
        date cash_ready_date "현금화 완료 예상일"
        bool meets_deadline "필요 시점까지 확보 가능?"
        bigint expected_cost "이자 손실·수수료·대출 이자 합계"
        varchar principal_loss_risk
        bigint loan_monthly_burden
        bigint expected_gain "운용 개선 시 기대 추가 수익"
        smallint rank_no "그룹 내 추천 순위 (규칙 엔진 산정)"
        text rationale "P12 근거 (RAG 출처 포함)"
        text caveats "P12 위험·주의사항"
        text ai_summary
        varchar verify_status
        bool is_selected "P13 고객 선택"
        timestamptz selected_at
        timestamptz created_at
    }
    %% [MVP] 대안을 구성하는 수단 (복합 대안은 최대 3개)
    alternative_items {
        bigint id PK
        bigint alternative_id FK, UK
        smallint seq_no UK "MVP 최대 3개 수단"
        varchar item_type
        bigint category_id FK "SPEND_CUT: 줄일 지출 분야"
        bigint goal_id FK "GOAL_*: 조정할 목표"
        date adjusted_target_date "GOAL_DATE: 바꾼 목표 시점"
        bigint asset_id FK, UK "TERMINATE/SELL: 해지·매도할 자산 (사용 가능 자산만)"
        bigint product_id FK "LOAN/SWITCH: 대출·갈아탈 상품"
        bigint amount "확보·절감·조정 금액 (월 절감이면 월 금액)"
        bigint cost
        date cash_ready_date
        varchar data_status
        text reason
        uuid[] source_chunk_ids "근거 vector_store.id"
    }
    %% [MVP] 실행 계획 (P13 고객 수정 + P14 선택안 재계산·계획 저장, P05 대시보드의 "선택 대안")
    action_plans {
        bigint id PK
        bigint user_id FK
        bigint run_id FK
        bigint alternative_id FK
        jsonb user_modifications "고객이 바꾼 금액·시점 {'items':[{'seqNo':1,'amount':3000000}]}"
        jsonb recalc_result "재계산 결과 (부족액·예상 잔액 요약)"
        bigint final_shortage "재계산 후 남은 부족액"
        varchar status
        timestamptz saved_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    analysis_runs {
        bigint id PK
    }
    categories {
        bigint id PK
    }
    life_goals {
        bigint id PK
    }
    assets {
        bigint id PK
    }
    products {
        bigint id PK
    }
    users {
        bigint id PK
    }
```

</details>

## 07 상품 연결 (테이블 3개)

**한 줄 설명**: 우리은행 예금·적금·대출 상품 정보를 금감원 API에서 받아 저장하고, 고객이 계획에 맞는 상품의 가입 페이지로 이동한 기록을 남깁니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| products | 상품 기본 정보 (API baseList 1건 = 1줄) | fin\_prdt\_cd, fin\_prdt\_nm, join\_member, spcl\_cnd, + 우리가 추가한 early\_termination\_rule, withdrawal\_restricted, join\_url |
| product\_rate\_options | 상품별 금리 옵션 (API optionList 1건 = 1줄) | save\_trm(기간), intr\_rate(기본 금리), intr\_rate2(우대 금리), lend\_rate\_min/max |
| product\_link\_events | 가입 페이지 이동 기록 | link\_url, status(이동/고객이 가입 표시), moved\_at |

**연결 읽기**

- products 1개 : product\_rate\_options 여러 줄. 한 상품에 6·12·24개월처럼 기간별 금리가 여러 개입니다.
- product\_link\_events는 어느 회원이(users), 어느 계획에서(action\_plans), 어떤 수단 때문에(alternative\_items), 어떤 상품으로(products) 이동했는지 가리킵니다.
- products는 03장(assets·debts), 06장(alternative\_items), 09장(knowledge\_documents)에서도 가리킵니다.

**왜 이렇게 설계했나**

- **금감원 '금융상품 한눈에' API 구조를 그대로**: 컬럼 이름이 API 필드명과 같아서 적재 코드가 단순하고, "데이터 출처가 어디냐"는 질문에 바로 답할 수 있습니다.
- **기본 정보와 금리 옵션을 나눔**: API가 baseList(상품)와 optionList(금리)를 따로 주기 때문입니다.
- **API에 없는 것만 추가**: 중도해지 이율 규칙, IRP처럼 인출이 막힌 상품 표시, 가입 URL은 규칙 엔진과 화면이 쓰려고 넣었습니다. raw\_data에는 API 원본을 통째로 보관합니다.
- **이동 ≠ 가입 완료**: 우리 서비스는 가입을 대신하지 않고 가입 페이지로 보내기만 합니다. 고객이 직접 "가입했어요"를 누른 경우만 USER\_JOINED가 됩니다.

**ERD 07 상품 연결**

![ERD 07 상품 연결](images/erd/07-products.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 07. 상품 연결 (테이블 3개)
---
erDiagram
    products ||--o{ product_rate_options : "product_id"
    users ||--o{ product_link_events : "user_id"
    action_plans |o--o{ product_link_events : "plan_id"
    alternative_items |o--o{ product_link_events : "alternative_item_id"
    products ||--o{ product_link_events : "product_id"
    %% [MVP] 상품 기본 정보 (API baseList 1건 = 1행 + 우리 서비스용 규칙 컬럼)
    products {
        bigint id PK
        varchar product_type
        varchar fin_co_no UK "API fin_co_no 금융회사 코드 (우리은행 0010001)"
        varchar kor_co_nm "API kor_co_nm 금융회사명"
        varchar fin_prdt_cd UK "API fin_prdt_cd 상품 코드"
        varchar fin_prdt_nm "API fin_prdt_nm 상품명"
        char dcls_month "API dcls_month 공시 제출월 'YYYYMM' (데이터 기준월)"
        varchar join_way "API join_way 가입 방법"
        varchar join_member "API join_member 가입 대상"
        smallint join_deny "API join_deny 1 제한없음 2 서민전용 3 일부제한"
        text spcl_cnd "API spcl_cnd 우대 조건"
        text mtrt_int "API mtrt_int 만기 후 이자율 (예적금)"
        bigint max_limit "API max_limit 최고 한도 (예적금)"
        text loan_inci_expn "API loan_inci_expn 대출 부대비용 (대출)"
        text erly_rpay_fee "API erly_rpay_fee 중도상환 수수료 (대출)"
        text dly_rate "API dly_rate 연체 이자율 (대출)"
        varchar loan_lmt "API loan_lmt 대출 한도 (대출)"
        text etc_note "API etc_note 기타 유의사항"
        date dcls_strt_day "API dcls_strt_day 공시 시작일"
        date dcls_end_day "API dcls_end_day 공시 종료일"
        jsonb early_termination_rule "중도해지 이율 규칙 {'tiers':[{'monthsMin':0,'rateRatio':0.1}]}"
        smallint settlement_days "매도·환매 후 현금 입금까지 영업일"
        bool withdrawal_restricted "IRP 등 인출 제한 → 추천 제외"
        varchar join_url "P15 가입 페이지 이동 URL"
        varchar data_source
        jsonb raw_data "API 원본 응답 (필드 누락 대비)"
        bool is_active
        timestamptz fetched_at "적재 시각"
    }
    %% [MVP] 상품 금리 옵션 (API optionList 1건 = 1행. 기간·적립방식·상환방식별 금리)
    product_rate_options {
        bigint id PK
        bigint product_id FK
        char intr_rate_type "API intr_rate_type S 단리 / M 복리"
        varchar intr_rate_type_nm
        char rsrv_type "API rsrv_type S 정액적립 / F 자유적립 (적금만)"
        varchar rsrv_type_nm
        smallint save_trm "API save_trm 저축 기간(개월)"
        numeric intr_rate "API intr_rate 기본 금리"
        numeric intr_rate2 "API intr_rate2 최고 우대 금리"
        varchar mrtg_type_nm "API mrtg_type_nm 담보 유형 (아파트 등)"
        varchar rpay_type_nm "API rpay_type_nm 상환 방식 (분할상환 등)"
        varchar lend_rate_type_nm "API lend_rate_type_nm 고정/변동"
        numeric lend_rate_min "API lend_rate_min 최저 금리"
        numeric lend_rate_max "API lend_rate_max 최고 금리"
        numeric lend_rate_avg "API lend_rate_avg 전월 평균 금리"
        jsonb raw_data "신용대출 등급별 금리(crdt_grad_*) 등 나머지"
    }
    %% [MVP] 상품 연결 (P15) - 실제 상품 가입 페이지로 이동만 기록. 이동 ≠ 가입 완료
    product_link_events {
        bigint id PK
        bigint user_id FK
        bigint plan_id FK
        bigint alternative_item_id FK
        bigint product_id FK
        varchar link_url
        varchar status "USER_JOINED 는 고객이 직접 '가입했어요' 표시한 경우만"
        timestamptz moved_at
        timestamptz joined_reported_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    alternative_items {
        bigint id PK
    }
    users {
        bigint id PK
    }
    action_plans {
        bigint id PK
    }
```

</details>

## 08 PB 상담·기록 (테이블 2개)

**한 줄 설명**: 고객의 PB(전문 상담사) 상담 신청과, 누가 고객 정보나 보고서를 열어봤는지 기록을 저장합니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| pb\_consultations | PB 상담 신청 | run\_id(공유할 분석), share\_agreed(공유 동의), request\_note, pb\_user\_id, status |
| audit\_logs | 열람 기록 (PB의 공유 분석 열람, 고객의 보고서 보기·내려받기) | actor\_user\_id(한 사람), target\_user\_id(정보 주인), action, run\_id, detail |

**연결 읽기**

- users가 두 번 나옵니다. pb\_consultations에서는 신청한 고객(user\_id)과 배정된 PB(pb\_user\_id), audit\_logs에서는 한 사람(actor)과 정보 주인(target)입니다. PB도 users에 role=PB로 들어 있기 때문입니다.
- pb\_consultations → analysis\_runs·action\_plans는 없어도 됩니다. 공유에 동의한 경우에만 분석을 연결합니다.

**왜 이렇게 설계했나**

- **보고서 없이도 상담 가능**: 서비스 흐름에서 확정된 내용입니다. 그래서 보고서가 아니라 분석 회차를 연결합니다.
- **공유는 동의한 경우만**: share\_agreed가 참이면 분석 회차와 동의 시각이 반드시 있어야 한다는 규칙을 DB가 직접 검사합니다.
- **보고서 테이블이 없는 이유**: 보고서 파일은 서버에 보관하지 않고, 저장된 분석 회차로 그때그때 만듭니다. 개인 금융정보가 담긴 파일을 쌓아 두지 않기 위해서입니다. 보기·내려받기 기록만 audit\_logs에 남깁니다.
- **열람 기록을 남김**: PB가 고객 정보를 열면 "누가 언제 봤는지" 남겨야 합니다. 금융 서비스의 개인정보 접근 관리에 해당합니다.
- **실제 PB 배정은 MVP에서 제외**: pb\_user\_id 칸은 만들어 두고, 배정 기능은 나중에 붙입니다.

**ERD 08 PB 상담·기록**

![ERD 08 PB 상담·기록](images/erd/08-pb-audit.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 08. PB 상담·기록 (테이블 2개)
---
erDiagram
    users ||--o{ audit_logs : "actor_user_id"
    users |o--o{ audit_logs : "target_user_id"
    analysis_runs |o--o{ audit_logs : "run_id"
    users ||--o{ pb_consultations : "user_id"
    analysis_runs |o--o{ pb_consultations : "run_id"
    action_plans |o--o{ pb_consultations : "plan_id"
    users |o--o{ pb_consultations : "pb_user_id"
    %% [MVP] PB 상담 신청 (P17) - 보고서 없이도 신청 가능, 분석 결과 공유는 동의한 경우만
    pb_consultations {
        bigint id PK
        bigint user_id FK
        bigint run_id FK "공유할 분석 회차 (NULL = 공유 안 함)"
        bigint plan_id FK
        bool share_agreed "분석 결과·보고서 PB 공유 동의"
        timestamptz share_agreed_at
        varchar request_note "상담 받고 싶은 내용"
        bigint pb_user_id FK "실제 배정은 MVP 제외"
        varchar status
        timestamptz scheduled_at
        text pb_memo
        timestamptz created_at
        timestamptz updated_at
    }
    %% [MVP] 개인정보 접근·보고서 이용 기록 (감사 로그, P16·P17) - v0.4 에서 report_logs 통합
    audit_logs {
        bigint id PK
        bigint actor_user_id FK "행동한 사람 (고객 본인 또는 PB)"
        bigint target_user_id FK "정보 주인"
        varchar action "VIEW_SHARED_ANALYSIS, VIEW_REPORT, DOWNLOAD_REPORT"
        bigint run_id FK "관련 분석 회차"
        jsonb detail "templateVersion, planId 등"
        timestamptz created_at
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    users {
        bigint id PK
    }
    analysis_runs {
        bigint id PK
    }
    action_plans {
        bigint id PK
    }
```

</details>

## 09 AI·RAG (테이블 2개)

**한 줄 설명**: AI가 대안을 설명할 때 참고하는 문서(상품설명서·약관·중도해지 규정·코칭 가이드)를 저장합니다. RAG는 "AI가 답하기 전에 관련 문서를 먼저 찾아 읽게 하는 방식"입니다.

| 테이블 | 하는 일 | 핵심 컬럼 |
| --- | --- | --- |
| knowledge\_documents | 원본 문서 목록 (어떤 문서를 언제 넣었는지) | doc\_type, title, version, effective\_date, chunk\_count, status |
| vector\_store | 문서를 잘게 나눈 조각 + 임베딩 벡터 | content(조각 글), metadata(어느 문서의 몇 쪽), embedding(숫자 1536개) |

**연결 읽기**

- knowledge\_documents → products (07장)는 없어도 됩니다. 특정 상품의 설명서면 연결합니다.
- knowledge\_documents 1개 : vector\_store 여러 조각. 점선은 FK가 아니라 metadata 안의 documentId로 이어진 "논리적 연결"이라는 뜻입니다.
- 06장 alternative\_items의 source\_chunk\_ids가 vector\_store 조각을 가리켜, "이 대안의 근거는 이 문서" 하고 출처를 보여 줍니다.

**왜 이렇게 설계했나**

- **vector\_store는 Spring AI 기본 구조 그대로**: Spring AI의 PgVectorStore가 쓰는 테이블 모양과 같아야 자동으로 저장·검색됩니다. 컬럼을 바꾸면 Spring AI가 못 읽습니다. 그래서 FK도 못 달고 metadata로 연결합니다.
- **원본 문서 목록을 따로 둠**: 약관이 바뀌면 문서 단위로 교체하고, AI 설명에 "출처: ○○ 약관 v2(기준일)"를 보여 줄 수 있습니다.
- **같은 PostgreSQL에 pgvector로**: 벡터 DB를 따로 두지 않아 서버 하나로 관리하고, 상품 테이블과 바로 함께 조회할 수 있습니다.
- **벡터 크기 1536은 임시**: 임베딩 모델이 정해지면 그 모델의 차원 수에 맞춰 바꿔야 합니다.

**ERD 09 AI·RAG**

![ERD 09 AI·RAG](images/erd/09-ai-rag.png)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
---
title: v0.4 09. AI·RAG (테이블 2개)
---
erDiagram
    products |o--o{ knowledge_documents : "product_id"
    knowledge_documents ||..o{ vector_store : "metadata.documentId (논리 연결)"
    %% [MVP] RAG 원본 문서 (상품설명서·약관·중도해지 규정·IRP 인출 규정·코칭 가이드)
    knowledge_documents {
        bigint id PK
        bigint product_id FK
        varchar doc_type
        varchar title
        varchar file_path
        varchar version
        date effective_date "문서 기준일"
        int chunk_count
        varchar status
        timestamptz ingested_at
        timestamptz created_at
    }
    %% [MVP] 벡터 저장소 - Spring AI PgVectorStore 기본 구조와 동일
    vector_store {
        uuid id PK
        text content
        json metadata
        vector embedding "TODO 임베딩 모델 미정. 모델 차원 수와 반드시 일치시킬 것"
    }
    %% (먼저 있어야 하는 다른 기능의 테이블 - 키만 표시)
    products {
        bigint id PK
    }
```

</details>

## 발표·팀 질문 대비

| 예상 질문 | 답 |
| --- | --- |
| 왜 DB를 하나만 썼나요? | 회원·상품·마이데이터가 서로 자주 연결됩니다. PostgreSQL 하나에 pgvector까지 올리면 조인이 쉽고 서버 관리도 하나로 끝납니다. |
| 테이블이 왜 26개인가요? | 서비스 흐름에서 쓰는 테이블만 남겼습니다. 28개에서 화면에 없는 기록용 2개(보고서 로그, AI 도구 호출 로그)를 빼고, 보고서 기록은 audit\_logs로 합쳤습니다. |
| AI가 금액을 틀리게 말하면요? | 금액은 규칙 엔진이 계산해 숫자 칸에 저장하고 AI는 글 칸만 씁니다. verify\_status로 한 번 더 검사합니다. |
| 자산을 고치면 예전 분석은 어떻게 되나요? | 그대로입니다. 분석 당시 값을 스냅샷으로 복사해 두고, 분석 회차는 수정하지 않습니다. |
| 보고서는 어디에 저장되나요? | 저장하지 않습니다. 저장된 분석 회차로 그때그때 만들고, 보기·내려받기 기록만 남깁니다. 개인 금융정보 파일을 쌓아 두지 않기 위해서입니다. |
| 상품 데이터 출처는요? | 금감원 '금융상품 한눈에' API입니다. 필드명을 그대로 컬럼으로 썼습니다. |
| 마이데이터는 진짜인가요? | 모의 데이터입니다. 실제 연동은 사업자 인가가 필요합니다. source·is\_mock 칸이 있어 나중에 바꿔도 테이블은 그대로입니다. |

### 아직 정하지 않은 것

| 항목 | 지금 설계 | 바뀌면 |
| --- | --- | --- |
| 사용자 / PB 구분 | users.role 컬럼 | admins 테이블로 바꾸면 users·pb\_consultations 수정 |
| 마이데이터 실제 / 모의 | 모의 | 테이블 수정 없음 |
| 분석 기간 기본값 | 12개월 | 기본값만 변경 |
| 임베딩 모델 | VECTOR(1536) | vector\_store.embedding 크기 변경 |
| 화면 번호 | 스키마 주석과 팀 노션의 P번호가 다름 | 팀 기준으로 주석 맞추기 |
