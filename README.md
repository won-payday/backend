<div align="center">

# 우리WON 페이데이 · Backend

**월급날, 세 친구와 함께.**

금융 계산과 AI 판단의 책임을 분리한 월급 배분 백엔드

`Java 21` · `Spring Boot 4.1.2` · `Spring AI 2.0.0` · `PostgreSQL 17`

[프로젝트 소개](https://github.com/won-payday) · [Frontend](https://github.com/won-payday/frontend) · [Infrastructure](https://github.com/won-payday/infra) · [공개 Mock 체험](https://payday-intro.vercel.app/demo/payday/intro)

</div>

> 우리WON 청년 IT 아카데미 · B반 2팀 WLP · 2026 최종 프로젝트. 교육용 금융 서비스 프로토타입으로, 실제 금융 거래 대신 합성 고객 데이터와 모의 금융기관·거래를 사용합니다. 공개 Mock 체험은 브라우저용 별도 시나리오입니다.

## Engineering results · 최종 발표에서 소개한 검증 성과

| **1,790개** | **99.68%** | **18/18건** |
| :---: | :---: | :---: |
| 날짜별 합성 데이터 정적 검증 시나리오 | 공통 분석 출력 토큰 감소 | 초기 DB 부정 데이터 삽입 거절 |
| 고객 유형 5종 × 기준일 358일 | 15,518 → 49 출력 토큰 | 12/02 초기 ERD v2.1 검증 |

- **금융 데이터:** 상품 정보 → 상품 약정 → 고객 계약 → 거래내역을 분리하고 고객별 합성 금융 데이터를 생성했습니다. 1,790은 정적 검증 시나리오 수로, 실모델 호출 횟수나 전체 E2E 성공 건수가 아닙니다. [Seed 문서](docs/seed/v2.1/README.md)
- **AI 응답 최적화:** 공통 분석에서 금융정보 전체를 다시 반환하는 대신 서버 원본과 요청 ID를 확인하는 `FACT_PACK_ACK`를 도입했습니다. 발표 자료의 개별 호출 비교에서 응답 시간은 30.697초 → 2.803초였습니다. 전체 분석 평균·비용 절감률·운영 SLA를 의미하지 않으며 원시 계측 로그는 이 문서 변경에서 재확인하지 않았습니다. [BE-04 사례](docs/engineering/CASE_STUDIES.md#be-04-ai-출력-불안정지연실호출-검증)
- **DB 무결성:** 초기 ERD v2.1 검증의 부정 삽입 거절 결과입니다. 이후 스키마의 제약 수 또는 운영 DB 실측 결과와 구분합니다. [BE-01 사례](docs/engineering/CASE_STUDIES.md#be-01-db-제약seed백업-복원-검증)

출처: 2026-12-10 최종 발표 자료의 기술·트러블슈팅 슬라이드 및 위 저장소 문서. 발표 수치는 해당 검증 범위에 한정합니다.

[기술 설계 및 구현 근거](docs/engineering/README.md) · [트러블슈팅 7개 사례](docs/engineering/CASE_STUDIES.md) · [로컬 실행](docs/GETTING_STARTED.md) · [API 명세](docs/api/README.md)

## 01. Backend at a glance

PAYDAY는 2030 직장인이 **이번 월급에서 필수 지출을 확보하고 남은 돈을 대출 상환·저축·투자에 배분**하도록 돕습니다. 백엔드는 금융 데이터의 조회·계산·검증부터 AI 분석, 고객 승인, 모의 실행, 대시보드 조회까지 담당합니다.

| 핵심 기능 | 백엔드 구현 |
| :--- | :--- |
| 금융정보 동의 및 조회 | 은행·카드·증권 모의 조회, 고객 소유권·동의 검증, 미확인 값과 0 구분 |
| 급여 및 정기지출 | 실제 입금 원천 기준 잔여 급여, 필수 생활비·납부 예정액, 급여일 영업일 보정 |
| 금융 계산 | 생활비, 대출 추가 상환, 적금·투자, 자산 구성 등 금액 및 약정 조건 검산 |
| AI 전략 비교 | 공통 분석 → 푸딩·위비·두지의 독립 후보 → 검증 → 첫 발표 및 요청형 의견 |
| 계획 선택 및 실행 | 선택·수정 검산, 최종 적용, 승인, 항목별 모의 실행 및 결과 조회 |
| 금융 관리 | 대시보드·캘린더·배분 이력, 급여 알림 및 관리자 운영 보조 기능 |

## 02. Software architecture

![소프트웨어 아키텍처 — React, REST API, Java 금융 계산, AI 오케스트레이션, PostgreSQL](docs/architecture/payday-software-overview.svg)

[SVG 원본](docs/architecture/payday-software-overview.svg)

도메인별 패키지와 계층형 아키텍처로 API, 금융 업무 로직, AI 호출, 데이터 저장의 책임을 분리했습니다.

<details>
<summary>소프트웨어 책임 흐름 · Mermaid 원본 보기</summary>

```mermaid
flowchart TD
    FE["React PWA"] --> API["REST API / 인증·소유권 검증"]
    API --> S["도메인 서비스"]
    S --> F["금융 원천 조회 및 Java 계산 엔진"]
    F --> A["AI 오케스트레이션"]
    A --> L["LlmClient / 승인된 공급자"]
    L --> A
    A --> V["JSON 계약·금융 검산"]
    F --> V
    V --> T["임시 분석 세션"]
    T --> P["고객 선택·계획 적용·승인"]
    P --> E["모의 금융 실행 및 거래 원장"]
    S --> DB[("PostgreSQL")]
    F --> DB
    T --> DB
    E --> DB
    E --> Q["대시보드·캘린더·이력"]
```

</details>

위 그림은 주요 애플리케이션 책임과 데이터 흐름을 요약한 개념도입니다. 실제 배포 토폴로지는 별도 인프라 문서를 참고합니다.

[12/02 MVP 설계 SVG](docs/architecture/payday_architecture_vector.svg) · [draw.io 편집 원본](docs/architecture/payday_architecture_vector.drawio) · [LLM 공급자 분리 설계](docs/architecture/LLM_PORTABILITY.md) · [시스템 인프라](https://github.com/won-payday/infra)

## 03. Engineering highlights

### 1) 금융 계산은 Java, 전략 판단은 AI

AI에게 금융 계산과 실행을 일임하지 않습니다. 원화 금액은 정수 `long/Long`, 금리·비율 및 정밀 중간값은 `BigDecimal`을 사용합니다. 상품 약정, 생활비, 대출 상환, 적금 납입, 투자 가능액을 서버에서 검산하고 미확인 조건을 확정하지 않습니다.

| 계산 책임 | 대표 구현 |
| :--- | :--- |
| 급여 잔여 원금 | [SalaryRemainingCalculator](src/main/java/com/won/payday/payday/service/SalaryRemainingCalculator.java) |
| 생활비 및 현금흐름 | [LivingCashflowCalculator](src/main/java/com/won/payday/ai/service/LivingCashflowCalculator.java) |
| 대출 상환 | [DebtRepaymentCalculator](src/main/java/com/won/payday/ai/service/DebtRepaymentCalculator.java) |
| 저축·투자 | [SavingInvestmentCalculator](src/main/java/com/won/payday/ai/service/SavingInvestmentCalculator.java) |
| 자산 구성 | [AssetCompositionCalculator](src/main/java/com/won/payday/ai/service/AssetCompositionCalculator.java) |

**선택 원금 정책:** 이번 급여의 고객 선택액만 배분합니다. 기존 계좌 잔액·미배분 급여·목적성 확보금·월급 외 유입을 배분 재원에 합산하지 않습니다. 필수 생활비(해당 주기 미납 카드 포함)·약정 원리금·적금 자동납입·증권 정기이체를 중복 없이 우선 배정하고, 기관 자동 처리분은 KEEP으로 구분합니다. 만기 지급 정보는 조회·캘린더 전용입니다.

### 2) 세 친구의 AI 오케스트레이션과 응답 검증

![AI 전략 생성과 금융 검증 흐름](docs/architecture/payday-ai-workflow.svg)

[SVG 원본](docs/architecture/payday-ai-workflow.svg)

<details>
<summary>AI 전략 생성 및 검증 흐름 · Mermaid 원본 보기</summary>

```mermaid
flowchart TD
    F["공통 금융 사실 및 계산값"] --> C["공통 분석"]
    C --> P["푸딩 · 안전"]
    C --> W["위비 · 균형"]
    C --> D["두지 · 성장"]
    P --> V["세 후보의 JSON·금융 조건·합계 검증"]
    W --> V
    D --> V
    V --> O["세 후보 VALID / 첫 발표 3개"]
    O --> R["선택 또는 요청한 상대 의견"]
    R --> S["수정 검산·최종 적용"]
    V -. "필요한 계산·제한된 교정" .-> F
```

</details>

- **구조화된 계약:** 역할별 프롬프트, JSON Schema, Java 검증기를 연결하고 모델의 출력 형식과 금융 유효성을 구분합니다.
- **추가 계산 및 실패 복구:** CALC 요청은 Java에서 검증·계산하고, 질문·계산 및 진행 상태를 체크포인트로 관리합니다. 검증을 통과하지 못한 결과는 정상 배분안으로 제공하지 않습니다.
- **요청형 회의:** 세 후보의 검산과 첫 발표를 마친 뒤 고객이 선택하거나 특정 조합의 의견을 요청합니다. 같은 조합의 결과는 재사용합니다.
- **공급자 분리:** `LlmClient`를 통해 OpenAI·Gemini 호환 호출을 분리합니다. 기본 실행은 AI OFF이며 실제 모델 호출에는 공급자·모델 승인과 런타임 설정이 필요합니다.

[오케스트레이션 코드](src/main/java/com/won/payday/ai/service/AnalysisWorkflow.java) · [LLM 경계](src/main/java/com/won/payday/ai/client/LlmClient.java) · [AI 계약 및 검증 문서](docs/ai/personas-v5/README.md) · [프롬프트 관리](src/main/resources/prompts/README.md)

### 3) 실제 금융상품 정보를 반영한 합성 데이터와 독립 검산

공시 상품 정보·약정, 고객별 금융 계약, 거래 원천을 분리합니다. 정상 시연용 P01~P05와 예외 조건을 관리하며 **구현 출력이나 LLM의 판단을 테스트 정답으로 사용하지 않습니다.**

대표 독립 기대값(P01, 2026-12-07 잔여 급여 정책):

| 항목 | 금액 |
| :--- | ---: |
| 이번 급여 입금 | 3,200,000원 |
| 급여에서 이미 사용한 금액 | −100,000원 |
| 선택 가능 상한 | **3,100,000원** |
| 필수 생활비 | 1,250,000원 |
| 약정 대출 상환 | 500,000원 |
| 적금 자동납입 | 300,000원 |
| 필수 배정 합계 | **2,050,000원** |
| 추가 배분 가능액(전액 선택) | **1,050,000원** |

전액이 아닌 3,000,000원만 선택하면 추가 배분 가능액은 950,000원이며 잔여 100,000원은 배분하지 않습니다. 위 표는 독립 fixture의 산술 기대값 예시이며 실모델 호출·실행 성공을 뜻하지 않습니다.

[독립 검산 JSON](src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json) · [합성 금융 Seed](docs/seed/v2.1/README.md) · [DB 검증 절차](docs/erd/v2.1/DB_REVIEW_WORKFLOW.md)

### 4) PostgreSQL 정합성과 안전한 금융 실행

- **저장 분리:** 분석·질문·후보·발언·수정 비교는 기한부 `analysis_session`으로 관리하고, 최종 적용 계획 및 승인·실행 증빙과 분리합니다.
- **스키마 관리:** JPA Entity와 ERD·데이터 사전, 복합 외래 키·CHECK·부분 UNIQUE 등의 PostgreSQL 제약을 대조합니다. JPA 자동 갱신만으로 처리할 수 없는 변경에는 별도 검증과 승인 절차를 둡니다.
- **거래 실행:** 고객 소유권, 승인 버전, 실행 전 확인 및 멱등성 키를 검증합니다. 행 잠금과 트랜잭션, 실행 상태 및 거래 원장을 사용해 중복 요청과 동시성에 대응합니다.
- **재처리 경계:** 동일 요청은 기존 결과를 확인하고 처리 중·실행 완료 상태와 미확정 결과를 구분합니다. 금융 거래는 모두 모의이며 증권계좌 이체는 실제 매수와 구분합니다.

[ERD](docs/erd/v2.1/ERD.md) · [저장 계약](docs/erd/v2.1/STORAGE_CONTRACT.md) · [모의 실행 서비스](src/main/java/com/won/payday/execution/service/MockExecutionService.java) · [거래 원장](src/main/java/com/won/payday/execution/service/MockExecutionLedger.java)

## 04. Tech stack

| 영역 | 기술 |
| :--- | :--- |
| Language / Build | Java 21 · Gradle Wrapper 8.14.3 |
| Framework | Spring Boot 4.1.2 · Spring MVC · Bean Validation |
| AI | Spring AI 2.0.0 · OpenAI 호환 SDK · 구조화 응답 검증 |
| Security | Spring Security · JWT · BCrypt |
| Persistence | Spring Data JPA · PostgreSQL 17 |
| Schema | JPA `ddl-auto: update` · ERD 및 변경 SQL 관리 (Flyway 미사용) |
| API / Monitoring | springdoc-openapi 3.1.1 · Actuator · Micrometer Prometheus |
| Test / CI | JUnit 5 · Mockito · GitHub Actions · 격리 PostgreSQL 검증 |
| Deployment | Docker · Jenkins · 이미지 digest 기반 배포 설계 |

버전 출처: [build.gradle](build.gradle), [Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties), [DB 관리 규칙](docs/erd/DB_RULES.md).

## 05. Project structure

```text
backend/
├── src/main/java/com/won/payday/
│   ├── global/             # 인증, 보안, 응답·예외, 공통 검증
│   ├── member/             # 고객·인증·설정
│   ├── mydata/             # 동의 및 금융기관 모의 조회
│   ├── account/            # 계좌
│   ├── transaction/        # 거래
│   ├── product/            # 금융상품
│   ├── expense/            # 정기지출
│   ├── payday/             # 급여 및 배분 재원
│   ├── ai/                 # 금융 계산, AI 계약·호출·검산
│   ├── allocation/         # 배분 계획
│   ├── execution/          # 승인·모의 실행
│   ├── dashboard/          # 대시보드 및 조회
│   ├── notification/       # 알림
│   └── admin/              # 관리자 운영 보조
├── src/main/resources/     # 프롬프트·스키마·합성 원천·설정
├── src/test/               # 단위·통합·회귀 테스트 및 독립 fixture
├── docs/                   # API·ERD·AI·Seed·CI·아키텍처 문서
├── scripts/                # 검증 및 관리 스크립트
└── .github/workflows/      # PR 검사 및 CI
```

도메인 내부에서는 필요한 경우 `controller / service / repository / domain / dto`로 책임을 나눕니다.

## 06. Getting started

**[상세 로컬 실행 가이드 →](docs/GETTING_STARTED.md)**

필수 환경: Git, JDK 21, Docker(개인 로컬 PostgreSQL 17). Gradle은 Wrapper를 사용하므로 별도 설치가 필요하지 않습니다.

```bash
git clone https://github.com/won-payday/backend.git
cd backend
git switch develop
```

[로컬 가이드의 DB 준비 및 환경 변수 설정](docs/GETTING_STARTED.md) 후 다음 명령으로 실행합니다. AI는 기본 OFF로 시작하며 실제 모델 API 키가 없어도 일반 기능을 실행할 수 있습니다.

| 환경 | 실행 명령 |
| :--- | :--- |
| Windows PowerShell | `.\gradlew.bat bootRun --args="--spring.profiles.active=local"` |
| Windows CMD | `gradlew.bat bootRun --args="--spring.profiles.active=local"` |
| macOS / Linux | `./gradlew bootRun --args='--spring.profiles.active=local'` |

| 로컬 확인 주소 | 용도 |
| :--- | :--- |
| [localhost:8080/actuator/health](http://localhost:8080/actuator/health) | 서버 헬스체크 |
| [localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html) | Swagger UI |
| [localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs) | 실행 중인 OpenAPI 문서 |

서버 기동과 고객별 Seed·시연 계정 준비, 실모델 연결은 별도 단계입니다. 기존 데이터를 임의 초기화하거나 공유 DEV/PRD DB에서 로컬 명령을 실행하지 않습니다.

## 07. Testing & CI

```bash
./gradlew test
./gradlew build
```

Windows에서는 `gradlew.bat`(PowerShell은 `.\gradlew.bat`)를 사용합니다.

| 검증 영역 | 대표 근거 |
| :--- | :--- |
| 금융 계산·독립 기대값 | [검산 fixture](src/test/resources/fixtures/verification/v2.1) |
| JSON 계약 및 AI 흐름 | [AI 테스트](src/test/java/com/won/payday/ai) |
| DB 스키마·Seed·JPA | [DB 테스트](src/test/java/com/won/payday/global/domain) |
| 모의 금융 실행 | [승인·실행 통합 테스트](src/test/java/com/won/payday/mydata/MockMydataPostgresIntegrationTest.java) |
| CI 및 격리 PostgreSQL | [워크플로](.github/workflows) · [Actions 실행 기록](https://github.com/won-payday/backend/actions) |

CI에는 빌드·테스트 및 PR 규칙 검사, 스키마·Seed·JPA·날짜별 금융 회귀 등의 전문 검증이 있습니다. 실제 공급자 호출은 일반 CI와 구분하며 승인된 격리 환경에서만 수행합니다. 테스트·CI 성공을 실제 배포, 모든 실모델 시나리오 성공 또는 금융 거래 보장으로 해석하지 않습니다.

## 08. Documentation

**[기술 설계 및 구현 근거](docs/engineering/README.md) · [트러블슈팅 사례](docs/engineering/CASE_STUDIES.md)**

| 문서 | 내용 |
| :--- | :--- |
| [로컬 실행 가이드](docs/GETTING_STARTED.md) | Windows CMD·PowerShell·macOS/Linux, Docker·DB·환경 변수 및 오류 해결 |
| [개발 기준](docs/README.md) | 확정 정책과 기능별 구현·검증 참조 |
| [API 명세](docs/api/README.md) · [OpenAPI](docs/api/openapi.yaml) | REST API 계약, 요청·응답 및 연동 |
| [ERD 관리](docs/erd/README.md) · [데이터 사전](docs/erd/v2.1/DATA_DICTIONARY.md) | DB 설계·제약·변경 관리 |
| [AI 개발 가이드](docs/ai/README.md) · [성향별 AI 계약](docs/ai/personas-v5/README.md) | 공급자·프롬프트·검증·실패 처리 |
| [합성 데이터 Seed](docs/seed/v2.1/README.md) | 시연 금융 원천과 적재 검증 |
| [CI 문서](docs/ci/) | 변경 영향도 및 전문 검증 |
| [최종 제출본 정합화 기록](docs/FINAL_DELIVERY.md) | 당시 기준 SHA와 산출물·잔여 검증 이력 |

### 브랜치와 검증 상태 (2026-12-12 확인)

- [develop](https://github.com/won-payday/backend/tree/develop)은 기본 개발 브랜치이며, [main](https://github.com/won-payday/backend/tree/main)은 시연·배포 기준입니다.
- [#150](https://github.com/won-payday/backend/pull/150)은 develop 대상 AI 원문 발언 개선 Draft입니다. [#243](https://github.com/won-payday/backend/pull/243)으로 일부 기능을 main에 백포트했습니다. main에는 검증을 통과한 모델 발언·후보 설명만 공개하는 처리, 공개 문구 검토 및 증권 예수금 분할 개선 코드가 포함됩니다. 이 변경을 develop에 이미 반영됐다고 가정하지 않습니다.
- #243에는 main의 GPT 모델 승인 설정이 포함되어 있으며, 별도 #150 작업 브랜치의 로컬 실모델 READY 검증은 해당 브랜치의 결과입니다. 실제 운영 환경의 모델 활성화·배포 및 전체 흐름 검증과 구분합니다. 위 기존 문서의 숫자·상태는 기록 시점 기준이며 최종 환경 실측값을 대신하지 않습니다.
- 배포·릴리스·실제 HA 검증은 [infra](https://github.com/won-payday/infra) 및 환경별 승인·검증 기록을 따릅니다. 내부망 LLM 전환은 [설계 목표](docs/architecture/LLM_PORTABILITY.md)이며 구현 완료로 표시하지 않습니다.

## 09. Collaboration

| 기여 영역 | 주요 담당 |
| :--- | :--- |
| 백엔드 설계·개발, 금융 데이터·검산, API·DB, AI | [이채원](https://github.com/cheiwonlee) |
| 배포·운영 인프라, 인증·AI 운영 및 통합 안정화 | [성루비](https://github.com/quipu1) |

전체 팀원 역할은 [조직 프로필](https://github.com/won-payday)을 참고합니다. 작업은 Issue → 작업 브랜치 → 구현·검증 → PR → 팀 리뷰 및 CI → 승인 후 병합 순서를 따릅니다. [팀 컨벤션](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md) · [AGENTS.md](AGENTS.md).

### 내부 원본 자료 관리

팀의 승인된 최신 기획·산출물 및 금융 약정 원본을 기준으로 구현 계약을 확인합니다. 공개 저장소에는 내부 공유 링크·비밀값·실제 고객 정보를 게시하지 않습니다. 검증 증빙은 합성 데이터와 공개 가능한 코드·문서·커밋으로 연결합니다.

---

<div align="center">

[Team WLP · PAYDAY](https://github.com/won-payday) · [Frontend](https://github.com/won-payday/frontend) · [Infrastructure](https://github.com/won-payday/infra)

</div>
