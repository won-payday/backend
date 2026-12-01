# 우리WON 페이데이 · 프론트엔드 개발 가이드

> **이 문서부터 읽어 주세요!** 화면을 처음 만드는 팀원이 어떤 데이터를 쓰고, 어느 API를 호출하고, 응답에 따라 어떤 화면을 보여줘야 하는지 순서대로 정리했습니다.
>
> 기준: 2026/12/01 11:17 최신 노션 기획안, API v0.2.0-review, ERD v2.1. 현재 API는 **리뷰용 설계안**이며 실제 서버 구현·연동이 완료된 상태가 아닙니다.

## 목차

1. [개발 시작 전에 확인할 것](#1-개발-시작-전에-확인할-것)
2. [프론트 실행 및 Mock 사용 방법](#2-프론트-실행-및-mock-사용-방법)
3. [전체 화면 흐름과 API](#3-전체-화면-흐름과-api)
4. [화면별 구현 방법](#4-화면별-구현-방법)
5. [API 응답을 읽는 방법](#5-api-응답을-읽는-방법)
6. [공통 처리 규칙 및 예외 상황](#6-공통-처리-규칙-및-예외-상황)
7. [개발 완료 전 체크리스트](#7-개발-완료-전-체크리스트)

---

## 1. 개발 시작 전에 확인할 것

### 어떤 문서를 봐야 하나요?

| 자료 | 언제 보면 되나요? |
| --- | --- |
| [최신 기획안 (12/01 11:17)](https://app.notion.com/p/2026-12-01-11-17-4293c9cbb5a4801684a9d1a5f0994324) | 화면에 어떤 기능과 설명이 필요한지 확인할 때 |
| 이 문서 | 각 화면에서 호출할 API와 데이터 흐름을 확인할 때 |
| [구글 산출물 3-3. API 명세서](https://docs.google.com/spreadsheets/d/1Gf4Wqilk05Qh7mGK6tSJEo0yVaSzQFUvJO39HcyDdCM/edit?gid=1857380196#gid=1857380196) | API 목록을 빠르게 찾아볼 때 |
| [상세 API 명세 (OpenAPI)](openapi.yaml) | 요청·응답 필드, 자료형, 필수 입력, 오류를 정확하게 확인할 때 |
| [화면 테스트용 Mock JSON](examples/README.md) | 백엔드 없이 화면에 데이터를 표시하는 테스트를 할 때 |
| [금융 데이터 Seed v2.1](https://github.com/won-payday/backend/tree/86debdae2df12c187e3076b14fdf2c0dbbbd277e/docs/seed/v2.1) | 개발·시연에 사용하는 금융 데이터의 원본과 출처를 확인할 때 |
| [팀 논의 사항](DECISIONS.md) | 아직 결정되지 않은 화면 동작을 확인할 때 |

**기능·정책은 최신 노션 기획안, 금융 데이터는 기존에 구축한 P01 고객 원천**을 기준으로 합니다. 예전 기능 명세와 기획안이 다르면 최신 기획을 따릅니다. API의 정확한 필드명과 타입은 OpenAPI를 참고하고, 차이가 발견되면 임의로 변경하지 말고 백엔드 담당자와 공유해 주세요.

### 우리 서비스에서 프론트가 해야 하는 일

| 프론트엔드 | 백엔드·AI |
| --- | --- |
| 고객 입력 받기, 화면 이동, 버튼 및 로딩 처리 | 금융 데이터 조회 및 거래 분류 |
| API로 입력을 보내고 응답에 따라 화면 표시 | 생활비·이자·상환액·자산 점수 계산 및 검증 |
| 원화 금액 표시, 그래프 및 비교 카드 구성 | AI 분석·회의 진행, 배분 후보 검증 |
| 사용자가 선택·승인한 내용을 전달 | 실행 가능 여부 확인, 모의 금융 실행 및 결과 저장 |

프론트에서 금융 계산을 다시 하지 않습니다. 금액·날짜·점수·금융 효과·실행 가능 여부는 서버가 제공한 결과를 사용합니다. 화면 표시를 위한 금액 포맷이나 입력 폼 검증은 프론트에서 처리해도 됩니다.

---

## 2. 프론트 실행 및 Mock 사용 방법

### 2-1. 프론트 프로젝트 실행

[frontend 저장소 README](https://github.com/won-payday/frontend/blob/develop/README.md)를 기준으로 Node.js 24를 사용합니다. 최신 develop을 확인하고 담당 작업 브랜치에서 진행합니다.

```bash
# frontend 저장소 폴더에서 실행
npm ci
npm run dev
```

브라우저에서 http://localhost:5173 에 접속합니다. 기존에 준비한 폴더와 공통 컴포넌트를 활용해 주세요.

| 폴더 | 무엇을 넣나요? |
| --- | --- |
| `src/pages` | 각 화면 |
| `src/features` | 급여, 분석, 배분 등 기능별 로직 |
| `src/api` | API 호출 및 요청·응답 타입 |
| `src/components/ui` | Button, Card, Money, AmountInput, StatusPanel, AllocationChart 등 공통 UI |
| `src/styles` | 공통 색상·간격·스타일 |

### 2-2. 백엔드가 아직 준비되지 않았다면?

**Mock JSON은 API가 응답한다고 가정하고 화면을 테스트하기 위한 데이터 파일**입니다. DB에 데이터를 직접 넣거나 실제 AI를 실행할 필요가 없습니다.

1. [예시 파일 목록](examples/README.md)에서 만들 화면에 해당하는 JSON을 찾습니다.
2. 응답의 `data` 안에 있는 값을 화면에 표시하고 로딩·미확인·오류 상태도 함께 만듭니다.
3. API 호출과 UI 표시를 분리해 두면 실제 서버가 구현됐을 때 JSON 대신 API 응답을 사용할 수 있습니다.

현재 프론트 저장소의 MSW(가짜 API 응답을 만드는 테스트 도구)는 **테스트에서만 활성화**됩니다. `npm run dev`만 실행한다고 실제 화면에 Mock API가 자동 연결되지는 않습니다. 화면 개발 중에는 JSON을 컴포넌트 테스트에 사용하거나 별도 로컬 테스트용 데이터 연결을 준비하세요. 개발용 Mock 모드를 앱에 추가할 경우 실제 API 모드와 분리하고 배포에 포함되지 않도록 팀과 협의합니다. [프론트 테스트 가이드](https://github.com/won-payday/frontend/blob/develop/docs/testing.md)

### 2-3. 우리가 사용하는 시연 고객 데이터

기획안의 숫자는 설명용 가상 예시입니다. 실제 개발·발표 시연은 기존 구축 데이터인 [Seed v2.1의 P01](https://github.com/won-payday/backend/blob/86debdae2df12c187e3076b14fdf2c0dbbbd277e/docs/seed/v2.1/customer/customer_seed.json)을 사용합니다. 현재 API JSON은 같은 P01의 v1.1 원천을 바탕으로 만들었으며, v2.1은 그 금융 수치를 보존하고 로그인 ID·확보금 등 구조를 추가한 버전입니다.

| 항목 | P01 원천 기준 |
| --- | ---: |
| 데이터 기준일 / 다음 급여일 | 2026-11-25 / 2026-12-24 |
| 이번 월급 | 3,200,000원 |
| 급여 계좌 잔액 | 3,450,000원 |
| 기타 은행 계좌 잔액 | 5,350,000원 |
| 기존 생활비 기준액 | 1,250,000원 |
| 대출 상환 예정액 | 500,000원 |
| 유지 예정 적금 | 300,000원 |
| 이미 확보한 적금 자금 | 250,000원 |
| 총 금융자산 / 대출 원금 잔액 | 23,200,000원 / 85,000,000원 |

[기초 금액 JSON](examples/p01-baseline.json)과 [원천 선별 JSON](examples/p01-source-facts.json)은 데이터를 확인하기 위한 참고 파일입니다. 화면 응답 JSON과 구조가 다르므로 API의 응답처럼 사용하지 않습니다.

> **중요:** 아직 최신 금융 계산과 AI 호출을 실행하지 않았습니다. 세 배분안은 P01을 이용한 화면 테스트 초안이며 선택·승인·실행할 수 없습니다. 목표 점수, 생활비 계좌 선택, 알림 동의 등은 새로 고객이 설정할 내용이지 기존 P01의 확정값이 아닙니다. 시연 로그인 ID는 P01이며 Seed 비밀번호는 비활성 상태라 실제 로그인이 성공한다는 뜻도 아닙니다. 성공 흐름 테스트는 별도의 명시적인 테스트용 가정으로 작성하고 실제 검증 결과와 섞지 않습니다.

---

## 3. 전체 화면 흐름과 API

API-28 등의 번호는 산출물에서 API를 찾기 위한 **식별 번호**입니다. 코드에는 실제 HTTP 메서드와 경로를 사용합니다.

```mermaid
flowchart TD
    A["로그인 · 서비스 진입"] --> B{"첫 이용 설정 완료?"}
    B -->|아니오| C["금융정보 연결 · 목표 점수 · 급여 설정 · 정기지출 확인"]
    C --> D["대시보드"]
    B -->|예| D
    D --> E["급여 입금 확인 · 배분할 금액 선택"]
    E --> F["AI 분석 및 필요한 질문"]
    F --> G["푸딩 · 위비 · 두지 회의"]
    G --> H["배분안 비교 · 선택"]
    H --> I["선택 원안 확인 · 필요하면 수정"]
    I --> J["고객 승인"]
    J --> K["실행 전 재확인 · 모의 실행"]
    K --> D
    D --> L["캘린더 · 배분 이력"]
```

| 순서 | 화면 | API 번호 |
| --- | --- | --- |
| 1 | 로그인 및 서비스 진입 | 28 → 01 |
| 2 | 금융기관 연결·정보 조회 | 02 → 03 → 04 |
| 3 | 자산 및 최초 설정 | 05 → 06 → 07 → 08~11 |
| 4 | 급여 확인 및 배분할 월급 선택 | 13 → 14 |
| 5 | AI 분석·추가 질문 | 15 → 16 ↔ 17 |
| 6 | 세 친구의 회의 | 16 |
| 7 | 세 가지 배분안 비교·선택 | 18 → 19 |
| 8 | 선택한 안 수정·비교 | 20 → 16 → 27 |
| 9 | 고객 승인·모의 실행 | 21 → 29 → 22 → 23 |
| 10 | 대시보드·캘린더·배분 이력 | 24~27 |

API-12는 **모의 은행 서버가 급여 입금을 알리는 전용 API**입니다. 프론트에서 직접 호출하지 않습니다.

---

## 4. 화면별 구현 방법

아래 경로는 공통 주소 `/api/v1`을 제외한 상대 경로입니다. `{planId}` 같은 중괄호 부분에는 이전 API가 실제로 반환한 ID를 넣습니다.

### STEP 1. 로그인 및 서비스 진입

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| ID·비밀번호 입력 후 로그인 | API-28 · `POST /auth/login` | `accessToken`, `user` |
| 로그인 후 서비스 진입 | API-01 · `GET /entry` | `next`, `completed` |

이메일 입력란은 필요 없습니다. 로그인 ID(`loginId`)는 현재 명세에서 영문·숫자 1~10자입니다. 로그인 성공 후 인증 토큰을 사용합니다. 서버의 `next`에 따라 INTRO(서비스 소개), CONNECT(기관 연결), SETTINGS(최초 설정), DASHBOARD(대시보드)로 이동합니다.

### STEP 2. 금융정보 연결

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 기관별 연결 동의 또는 거절 | API-02 · `POST /consents` | `consentId`, `active` |
| 동의한 기관의 데이터 불러오기 | API-03 · `POST /syncs` | `syncId` |
| 조회 완료 여부 확인 | API-04 · `GET /syncs/{syncId}` | `state`, `scopes` |

우리은행 급여·생활비 계좌 연결을 진행하고, 카드·증권은 고객이 동의한 기관만 조회합니다. 선택 기관을 연결하지 않아도 진행할 수 있습니다. 미연결·조회 실패를 '보유 자산 0원'으로 표시하지 않습니다. 조회 중에는 로딩, 실패한 범위에는 사유 및 다시 조회할 경로를 표시합니다.

### STEP 3. 자산 조회 및 최초 설정

| 화면·행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 자산 현황 | API-05 · `GET /assets` | `accounts`, `holdings`, `groups`, `currentScore`, `scoreDistribution` |
| 목표 구성 점수 설정 | API-06 · `PUT /settings/asset-goal` | `targetScore` |
| 급여·생활비 계좌, 회사, 급여일, 알림 설정 | API-07 · `PUT /settings/payroll` | 저장된 계좌·급여 설정 |
| 정기지출 목록 확인 | API-08 · `GET /expenses` | `schedules`, `needsClassification` |
| 정기지출 수정 | API-09 · `PATCH /expenses` | 변경된 정기지출 목록 |
| 분류가 불확실한 거래 확인 | API-10 · `PUT /transactions/{transactionId}/classification` | 확정된 `category` |
| 설정 완료 | API-11 · `POST /onboarding/complete` | `next`, `completed` |

구성 점수는 1~6점이며 현재 점수와 고객이 직접 설정하는 목표 점수를 구분합니다. 현재 점수가 미확인이면 '계산 전'을 표시합니다. 급여·생활비 계좌는 조회된 고객 계좌에서 선택합니다. 실제 조회·설정 전 값을 임의로 정하지 않습니다.

**화면 테스트 자료:** [assets.json](examples/assets.json), [expenses.json](examples/expenses.json)

### STEP 4. 급여 확인 및 배분할 금액 선택

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 급여 알림 또는 대시보드에서 급여 확인 | API-13 · `GET /salaries/{salaryId}` | `amountKrw`, `selectableMaxKrw`, `eligibility`, `existingPlanId` |
| 이번 월급 중 배분할 금액 확정 | API-14 · `POST /plans` | `planId`, `version`, `principalKrw` |

월급 입금액과 실제로 선택 가능한 금액은 다를 수 있습니다. `selectableMaxKrw`가 null이면 한도를 모르는 상태입니다. 서버가 배분 가능 여부를 확인하기 전 승인 가능한 금액으로 표시하지 않습니다. 이미 계획이 있으면 `existingPlanId`를 사용해 기존 계획으로 복귀합니다.

예를 들어 고객이 P01의 월급 전체를 배분하겠다고 선택하는 요청 형식은 다음과 같습니다. 실제 접수 가능 여부는 서버가 판단합니다.

```json
{
  "salaryId": "P01-SAL-20261125",
  "principalKrw": 3200000
}
```

API-14 응답의 `planId`와 `version`을 이후 분석 API에 사용합니다.

### STEP 5. AI 분석 및 추가 질문

| 고객 행동·상황 | 호출할 API | 응답에서 확인할 값 |
| --- | --- | --- |
| 분석 시작 버튼 | API-15 · `POST /plans/{planId}/runs` | `runId`, `state`, `phase` |
| 분석 진행 화면 | API-16 · `GET /runs/{runId}` | `state`, `phase`, `currentQuestion`, `currentRunId` |
| 질문에 답변 또는 건너뛰기 | API-17 · `POST /runs/{runId}/questions/{questionId}/answers` | 갱신된 분석 정보 |

분석 시작 요청은 API-14가 반환한 `version`을 `planVersion`으로 전달합니다. HTTP 202는 분석을 **접수했다**는 뜻이지 결과가 준비됐다는 뜻이 아닙니다. API-16으로 상태를 반복 조회합니다(폴링). 같은 분석 시작 버튼을 자동으로 반복 호출하지 않습니다.

| `state` 값 | 화면에서 처리할 내용 |
| --- | --- |
| `RUNNING` | 분석 중 표시. `phase`에 따라 진행 단계 변경 |
| `NEEDS_CALCULATION` | 백엔드 계산 중 표시 |
| `NEEDS_REANALYSIS` | 변경된 조건으로 다시 분석 중 표시 |
| `NEEDS_INPUT` | `currentQuestion`을 표시하고 고객 답변 대기 |
| `READY` | 분석이면 후보 비교, 수정 분석이면 원안·수정안 비교 화면 |
| `BLOCKED` | 진행 불가 사유(`issues`) 표시 |
| `FAILED` | 실패 사유 및 재시도 안내 |

진행 중에는 API-16으로 조회하고, 질문이 오면 답변을 기다립니다. 응답의 `currentRunId`가 바뀌면 새 ID로 조회를 전환합니다. 화면 이탈, 질문 대기 및 종료 상태에서는 불필요한 반복 요청을 중단합니다. 조회 간격은 1~2초를 우선 제안하지만 팀과 협의합니다.

**질문 화면:** `currentQuestion.text`를 보여주고, `choices`를 선택 버튼으로 표시합니다. `allowDirectAmount`가 true일 때만 직접 금액 입력, `allowSkip`가 true일 때만 건너뛰기를 제공합니다. `requiresGlobalConfirmation`에 따라 전체 배분안에 적용할 조건인지 확인합니다.

P01 예시에서 '기존 납입 계획 유지'를 선택했을 때 API-17에 보내는 JSON:

```json
{
  "revision": 1,
  "factPackVersion": null,
  "answerType": "OPTION",
  "optionId": "maintain",
  "globalApplicationConfirmed": true
}
```

위의 버전과 선택지는 [question.json](examples/question.json)에 대응하는 예시입니다. 실제 요청은 방금 받은 분석의 revision·factPackVersion·questionId·optionId를 사용합니다. 직접 입력은 `DIRECT_AMOUNT` + `amountKrw`, 건너뛰기는 `SKIP`으로 전달합니다. 답변 후 반환된 분석 ID로 상태를 다시 확인합니다.

**화면 테스트 자료:** [running.json](examples/running.json), [question.json](examples/question.json), [blockedComparison.json](examples/blockedComparison.json)

### STEP 6. 푸딩·위비·두지 회의

별도의 회의 실행 API를 만들거나 프론트에서 AI를 직접 호출하지 않습니다. API-16의 `speeches` 배열에 들어오는 공개 발언을 보여줍니다.

| 응답 필드 | 화면에서의 의미 |
| --- | --- |
| `role` | PUDDING=푸딩, WIBI=위비, DUJI=두지 |
| `message` | 캐릭터가 말하는 내용 |
| `seq` | 발언 표시 순서 |
| `messageId` | 같은 발언 중복 표시 방지 |
| `stage` | 첫 입장(OPENING), 상대 의견 검토(RESPONSE), 최종 입장(FINAL) |

회의 발언을 `seq` 순서대로 렌더링하고, 다시 조회할 때 같은 `messageId`를 중복 추가하지 않습니다. 고객에게 보여줄 채팅 발언 수는 아직 논의 중이므로 6개 또는 9개로 하드코딩하지 않습니다. 내부 AI 호출 횟수와 화면에 보여주는 채팅 수는 별개입니다.

**화면 테스트 자료:** [meeting.json](examples/meeting.json)

### STEP 7. 배분안 비교 및 선택

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| AI 분석 결과 보기 | API-18 · `GET /runs/{runId}/candidates` | `candidates` |
| 원하는 배분안 선택 | API-19 · `PUT /plans/{planId}/selection` | `selectedCandidateId`, `version` |

세 캐릭터의 배분안은 **각각 이번 월급 전체에 대한 독립적인 제안**입니다. 세 안의 금액을 합치지 않고 각 카드 또는 그래프로 비교합니다.

| 후보의 필드 | 화면에서의 의미 |
| --- | --- |
| `lines` | 생활비·추가 여유금·필수 대출 상환·추가 상환·저축·투자 항목 |
| `advantages`, `drawbacks` | 장점·단점 |
| `targetScore`, `postDepositScore` | 고객 목표 점수·입금 후 예상 점수 |
| `hypotheticalPurchaseScore` | 가상 매수 시 예상 점수. 실제 매수 후 점수가 아님 |
| `validationStatus`, `selectable`, `issues` | 검증 결과, 선택 가능 여부, 제한 사유 |

**금액 세 가지를 구분해 주세요.** 예를 들어 P01은 기존 적금 확보금 250,000원과 유지 예정 납입액 300,000원이 있습니다.

- `amountKrw`: 이번 월급에서 새로 배정할 금액. 화면 예시에서는 50,000원.
- `existingFundingKrw`: 기존에 확보한 돈. 화면 예시에서는 250,000원.
- `executionTotalKrw`: 실제 실행할 총액. 최신 계산·조건 검증 전에는 null.

기존 확보금을 월급에서 다시 빼거나 신규 배정액 합계에 더하지 않습니다. 실제 실행 총액은 서버가 확정합니다. `selectable=true`인 최신 검증 후보만 선택 가능하며, 현재 Mock은 모두 false입니다. API-19에 보낼 `candidateId`, `runId`, `revision`, `factPackVersion`, `planVersion`은 해당 화면의 최신 응답에서 가져옵니다.

**화면 테스트 자료:** [candidates.json](examples/candidates.json)

### STEP 8. 선택한 배분안 수정

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 금액·일정 수정 후 재분석 요청 | API-20 · `POST /plans/{planId}/revisions` | 접수된 `runId` |
| 수정 결과 확인 | API-16 · `GET /runs/{runId}` | `impact`, `state` |
| 선택 원안 및 최신 계획 다시 보기 | API-27 · `GET /plans/{planId}` | `original`, `latest`, `impact` |

API-20은 수정 결과를 즉시 반환하지 않고 202로 접수한 후 다시 조회하는 방식의 검토안입니다. 수정 중에는 로딩을 표시합니다. `impact.original`(최초 선택 원안), `impact.edited`(수정안), `changes`, `benefits`, `tradeoffs`를 비교해 보여줍니다. 원안을 프론트에서 덮어쓰지 않습니다. `executable`이 false 또는 null이면 승인 버튼을 활성화하지 않습니다.

**화면 테스트 자료:** [editComparison.json](examples/editComparison.json)

### STEP 9. 고객 승인 및 모의 실행

**승인과 실제 실행은 서로 다른 단계**입니다. 고객이 승인했다고 이체가 완료된 것으로 표시하면 안 됩니다.

| 고객 행동 | 호출할 API | 다음 처리 |
| --- | --- | --- |
| 최종 배분 계획 승인 | API-21 · `POST /plans/{planId}/approvals` | `approvalId`, 승인 항목 `items` 확인 |
| 실행할 항목 선택 후 조건 확인 | API-29 · `POST /plans/{planId}/items/{itemId}/execution-check` | `status`, `checkRef`, 견적·잔액·사유 확인 |
| 조건이 맞는 경우 고객 실행 확인 | API-22 · `POST /plans/{planId}/items/{itemId}/executions` | `executionId` |
| 모의 실행 결과 확인 | API-23 · `GET /executions/{executionId}` | `status`, `executedKrw`, `remainingKrw` |

실행 전 확인이 READY이고 유효한 `checkRef`가 있을 때만 고객에게 실행을 확인받습니다. NEEDS_REVIEW나 BLOCKED이면 사유를 표시하고 다시 확인·승인해야 합니다. KEEP은 기존 계좌에 돈을 남기는 항목으로 별도 이체하지 않습니다. 증권계좌에 입금하는 것은 주식·ETF를 매수하는 것과 다릅니다.

| 실행 결과 `status` | 화면 처리 |
| --- | --- |
| PENDING | 처리 중. 실행 버튼을 막고 기존 실행 ID로 결과 조회 |
| SUCCEEDED | 성공한 금액 표시. 완료 금액 다시 실행 금지 |
| PARTIALLY_SUCCEEDED | 성공 금액과 남은 금액 표시. 나머지는 다시 확인 |
| FAILED / DEFERRED | 실패 또는 보류 사유 표시. 최신 조건을 확인한 후 새 실행 안내 |
| UNKNOWN | 결과 확인 필요. 확인 전 새 실행 금지 |

#### 실행 버튼을 눌렀는데 응답이 없으면?

네트워크가 끊겼다고 금융 실행에 실패한 것은 아닙니다. 실행 버튼을 다시 누르게 하기 전에 기존 요청의 결과를 확인합니다.

1. 실행 ID(`executionId`)를 받았다면 API-23으로 조회합니다.
2. 실행 ID를 받지 못했다면 처음 보낸 **동일한 멱등 키(Idempotency-Key)와 동일한 요청 본문**으로 API-22를 다시 호출합니다. 이미 접수된 건이면 HTTP 200으로 기존 실행 ID와 상태를 받습니다. 200 자체를 금융 성공으로 표시하지 않습니다.
3. 처리 중(PENDING) 또는 결과 확인 필요(UNKNOWN)라면 다른 키를 만들어 재실행하지 않습니다. 서버가 중단된 요청을 별도로 확인하고 정리합니다. API-23 조회는 금융 작업을 실행하지 않습니다.
4. 다른 키로 같은 항목을 요청해 `EXECUTION_IN_PROGRESS` 오류(409)가 발생하면 응답에 있는 본인의 기존 `executionId`를 조회합니다. API-29가 BLOCKED로 응답하면 새 실행 토큰을 요청하지 않습니다.
5. 실패·보류 또는 일부 성공이 확정되면 최신 잔여액, 조건·견적을 API-29로 확인하고 고객 확인 및 필요한 재승인 후 새 키로 요청합니다. 이미 성공한 금액은 다시 실행하지 않습니다.

`IDEMPOTENCY_CONFLICT`(409)는 같은 키를 다른 요청에 사용했다는 의미입니다. 원래 요청과 결과를 먼저 확인합니다. 조회 장애(503)에서는 결과를 확정하지 않고 연결 회복 후 기존 요청을 확인합니다.

**화면 테스트 자료:** [executionCheck.json](examples/executionCheck.json)은 실행 불가 예시이고, [executionPending.json](examples/executionPending.json)은 처리 중 상태의 독립적인 형식 예시입니다. 앞 파일에서 막힌 실행이 뒤 파일로 이어진 실제 거래 기록이 아닙니다.

### STEP 10. 대시보드·캘린더·배분 이력

| 화면 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 대시보드 | API-24 · `GET /dashboard` | `hasPlan`, `remainingLivingKrw`, `spentKrw`, `extraCashKrw`, `pending`, `currentSalaryId` |
| 월별 캘린더 | API-25 · `GET /calendar?month=2026-12` | `days`, `entries` |
| 이전 월급 배분 이력 | API-26 · `GET /plans` | `items`, `nextCursor` |
| 이력 상세 | API-27 · `GET /plans/{planId}` | `plan`, `original`, `latest`, `executions` |

계획이 없을 때는 [dashboardEmpty.json](examples/dashboardEmpty.json)을 참고합니다. 캘린더는 [calendar.json](examples/calendar.json)의 날짜별 항목과 예정·실제 상태를 사용합니다. 선택하지 않은 후보의 금액이나 아직 성공하지 않은 거래를 실제 사용 금액에 합치지 않습니다.

---

## 5. API 응답을 읽는 방법

### 5-1. 주소와 공통 API 호출

로컬에서 프론트는 5173 포트, 백엔드는 8080 포트를 사용합니다. 기존 Vite 설정은 `/api` 요청을 백엔드로 전달합니다. 공통 Axios 클라이언트는 `src/api/client.ts`에 이미 있습니다.

- 기본 경로: `/api/v1`
- 자산 조회: `GET /api/v1/assets`
- 기존 `apiClient`의 baseURL을 쓰면 코드에서 상대 경로 `/assets`만 전달합니다. `/api/v1`을 두 번 붙이지 않습니다.

```ts
// 예: assets 화면의 조회 코드 (상대 경로 사용)
import { getApiData } from './client';

const assets = await getApiData<Assets>('/assets');
```

위 코드는 `src/api` 안에서 호출하는 형태의 예시입니다. Assets 타입은 OpenAPI를 보고 정의합니다. 기존 `getApiData`는 공통 응답의 data를 꺼내 주는 GET 조회 함수입니다. POST/PUT/PATCH 요청 함수, 인증 토큰 연결 등은 실제 화면 구현 시 추가해야 합니다.

### 5-2. 성공 및 실패 응답

모든 API는 공통 응답 구조를 사용합니다. 실제 화면 데이터는 `data`에 들어 있습니다.

```json
{
  "success": true,
  "data": {
    "next": "CONNECT",
    "completed": false
  },
  "error": null
}
```

이는 서비스 진입 API의 응답 형태 예시입니다. 실패 시에는 `data`가 null이고 `error`에 오류가 들어옵니다.

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "QUOTE_CHANGED",
    "message": "견적이 변경되어 다시 확인해 주세요."
  }
}
```

[conflict.json](examples/conflict.json)은 오류 화면 테스트에 사용할 수 있습니다. HTTP 상태 코드와 success/error를 함께 처리합니다.

### 5-3. 화면 이동에 필요한 ID

| ID·버전 | 어디서 받나요? | 어디에 사용하나요? |
| --- | --- | --- |
| `salaryId` | 급여 확인 및 대시보드 응답 | 배분 계획 생성 |
| `planId`, `version` | 계획 생성·선택·상세 응답 | 분석, 수정, 승인 |
| `runId`, `revision`, `factPackVersion` | 분석 시작·진행 응답 | 질문 답변, 최종 후보 선택 |
| `questionId` | 현재 질문 | 해당 질문의 답변 |
| `candidateId` | 최종 후보 목록 | 고객 선택 |
| `approvalId` | 고객 승인 응답 | 실행 전 확인·실행 |
| `checkRef` | 실행 전 확인 응답 | 확인된 조건으로 실행 |
| `executionId` | 실행 요청 응답 | 실행 결과 조회 |

계획의 `version`은 후속 요청의 `planVersion`으로 전달합니다. 분석 버전(`revision`, `factPackVersion`)과 서로 다른 값입니다. 예시 파일 속 ID와 버전을 실제 요청에 그대로 고정하지 않고 서버의 최신 응답을 사용합니다.

---

## 6. 공통 처리 규칙 및 예외 상황

| 상황 | 프론트에서 지킬 것 |
| --- | --- |
| 금융 숫자 | 원화 금액은 원 단위 숫자로 받습니다. 화면에 3,200,000원처럼 포맷합니다. |
| 미확인 값 | null은 미확인, 0은 실제 0입니다. null을 0으로 바꾸지 않습니다. 날짜는 KST 기준이며 서버가 제공한 날짜를 사용합니다. |
| 인증 | 로그인 후 고객용 API에는 Authorization: Bearer 토큰을 전달합니다. 실제 인증 연동 전에는 Mock으로만 테스트하며 비밀번호·비밀키를 코드에 저장하지 않습니다. |
| 중복 클릭 | Idempotency-Key가 필수인 API는 같은 작업·같은 본문의 재시도에 같은 키를 사용합니다. 버튼을 처리 중 비활성화하고 변경된 요청에 이전 키를 재사용하지 않습니다. |
| 202 응답 | 접수 완료일 뿐입니다. 분석·수정·실행 결과를 각각 조회합니다. |
| 401 / 403 | 로그인 재확인 또는 권한 안내 |
| 409 | 오래된 분석·계획 버전, 견적 변경, 중복 등. 최신 상태 다시 조회 |
| 400 / 422 | 입력값 또는 업무 조건 안내 |
| 404 / 500 / 503 | 대상 없음 또는 일시 장애 안내. 알 수 없는 오류 코드도 일반 안내를 표시 |
| 실행 결과 미확인 | 기존 executionId로 결과를 확인합니다. ID를 못 받았으면 원래 키·본문을 재사용합니다. PENDING/UNKNOWN에서는 새로운 키로 실행하지 않습니다. |

Idempotency-Key는 API-02, 03, 09, 11, 14, 15, 17, 20, 21, 22의 요청 헤더에 필요합니다. 동일 작업의 키 관리, 분석 재시도 제한과 일부 AI 실패 처리 등은 [공통 API 규칙](API_RULES.md) 및 [팀 논의 사항](DECISIONS.md)을 참고합니다. 실제 인증·요청 함수·타임아웃 및 재승인 방식은 구현과 함께 검토하며 임의로 확정하지 않습니다.

## 7. 개발 완료 전 체크리스트

- [ ] 최신 기획의 화면 흐름대로 연결되고 뒤로 가기/다시 조회가 동작합니다.
- [ ] 화면 데이터는 P01 원천과 API 명세를 사용하며 가상 기획 예시의 금액을 하드코딩하지 않았습니다.
- [ ] 금액 표시, 미확인(null), 로딩, 실패, 빈 목록을 구분합니다.
- [ ] 분석 중 조회, 질문 답변, 회의 발언의 중복 방지, 최신 분석 ID 전환을 테스트했습니다.
- [ ] 미검증 후보와 실행 불가 계획의 선택·승인·실행 버튼이 비활성화됩니다.
- [ ] 승인과 실행 결과를 구분하고 중복 실행을 방지합니다. 응답 유실, 동일 키 PENDING, 실패·보류, UNKNOWN, 409 중복 처리도 확인합니다.
- [ ] 실제 서버를 연동할 때 Mock 모드를 끄고 인증, 요청·응답 및 오류를 검증합니다.
- [ ] frontend 저장소에서 `npm run lint`, `npm test`, `npm run build`를 실행하고 PR에 결과와 화면 캡처를 남깁니다.

아직 결정되지 않은 UI 정책이나 API 계약의 차이는 [팀 논의 사항](DECISIONS.md)에서 확인하고 백엔드 담당자와 협의합니다.

<details>
<summary>참고: 기존 API v0.1.0 경로를 사용하고 있었다면 펼쳐 주세요</summary>

### 이전 GitHub v0.1.0과 경로 매핑
| 이전 GitHub 경로 | 개정 경로 |
|---|---|
| /members/me | /entry (사용자 표시 정보는 /auth/login 결과) |
| /mydata/status, /mydata/sync | /consents, /syncs, /syncs/{syncId} |
| /accounts, /payday/settings | /assets, /settings/payroll, /settings/asset-goal |
| POST /expenses, PUT /expenses/{expenseId} | PATCH /expenses |
| /payday/deposits, /payday/deposits/{transactionId}/classification | /internal/payroll-events, /salaries/{salaryId}, /transactions/{transactionId}/classification |
| POST /allocations | POST /plans + POST /plans/{planId}/runs |
| GET /allocations/{allocationId} | GET /runs/{runId}, GET /runs/{runId}/candidates, GET /plans/{planId} |
| /allocations/{allocationId}/answers, /retry | /runs/{runId}/questions/{questionId}/answers, POST /plans/{planId}/runs(retryOfRunId) |
| PATCH /allocations/{allocationId}, /confirm | POST /plans/{planId}/revisions, POST /plans/{planId}/approvals |
| GET /allocations | GET /plans |
| /allocation-items/{itemId}/execution-check, /execute, /executions | /plans/{planId}/items/{itemId}/execution-check, /plans/{planId}/items/{itemId}/executions, GET /executions/{executionId} |
| /dashboard, /calendar | 유지 (응답·월 조회 형식 보완) |

기존 v0.1.0 경로와 새 경로를 동시에 구현하지 않는다. 별도 호환 경로 필요 시 팀 결정.

</details>

## PR #50 리뷰 보완 계약 (2026-12-01)

- API-03/04: 최초 조회는 `consentIds`, 부분 재조회는 이전 `retryOfSyncId` + 실패한 `retryScopes`를 함께 전달한다. 새 재조회에는 새 멱등 키, 동일 키/본문 재전송은 기존 접수 결과를 반환한다. 202는 접수이며 API-04로 완료를 확인한다.
- API-13: `creditedDate`는 실제 입금 날짜, `creditedAt`은 실제 시각이 확인된 경우만 반환한다. P01의 시각은 미확인(null).
- API-17: OPTION은 optionId만, DIRECT_AMOUNT는 amountKrw만, SKIP은 둘 다 생략. 잘못된 조합은 400.
- API-20: 기존 201 Impact 대신 202 Run + 폴링은 **프론트 합의 전 제안**이다.
- API-21/22/29: 승인 항목의 `lineId`가 URL의 `itemId`이다. 임시 후보 lineId는 실행할 수 없다. READY만 만료시각 있는 확인 토큰을 발급한다. 재승인 필요 또는 차단이면 토큰 null. 변경된 조건은 기존 성공 금액을 보존하고 미실행 잔여액에 대해서만 재승인한다.
- API-22: 다른 키로 동일 항목을 실행하는 중이면 409 EXECUTION_IN_PROGRESS와 본인 `error.executionId`를 반환한다. API-23으로 상태를 확인하고 중복 실행하지 않는다.
- API-28: 미등록 ID와 비밀번호 불일치의 응답은 동일 401 INVALID_CREDENTIALS; 동일 비용의 해시 검증 경로를 사용한다.
- API-12: 모의 기관 서버 전용. 프론트에서 호출하지 않는다.
- 합성 `contract-demo-*` 예시는 API 응답 구조와 상태 전이 확인용이다. P01 금융 검증 및 실제 시연 결과가 아니며 P01 미검증 예시와 혼용하지 않는다.
