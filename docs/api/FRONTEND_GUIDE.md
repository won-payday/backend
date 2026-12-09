# 우리WON 페이데이 · 프론트엔드 개발 가이드

> **프론트엔드를 처음 개발하는 분도 이 문서부터 읽어 주세요!** 담당 이슈를 확인하고, 가상 응답(Mock)으로 화면을 먼저 구현한 뒤 실제 서버에 연결하는 방법을 단계별로 안내합니다.
>
> 기능·서비스 동작은 팀의 최신 단계별 기능 명세, 최종 HTML 및 확정 정책을 우선합니다. 금융 시연 기대값은 팀 내부 독립 검산 시나리오와 저장소의 정책 버전별 fixture를 참고합니다.
>
> API v0.3.0-review 목표 계약(12/04 정책 반영). 목표 명세와 실제 코드·PR 병합·DEV 배포·통합 검증을 구분한다. 개발 시작 시 [최신 develop](https://github.com/won-payday/backend/tree/develop), [PR](https://github.com/won-payday/backend/pulls), [CI](https://github.com/won-payday/backend/actions) 및 대상 환경 응답을 확인한다. 특정 커밋이나 경로 수를 현재 구현의 근거로 고정하지 않는다. 실제 미연동 범위만 Mock으로 개발하며 시연 검산은 별도다.

## 실제 API 연동 확인 방법

| 구분 | API | 프론트 작업 기준 |
| --- | --- | --- |
| 진입·동의·조회·설정·급여·인증 | 01~05, 07~11, 13, 28 | 현재 Controller·DTO와 실제 DEV 응답을 확인 후 연결. 실패/미확인과 0을 구분 |
| 기관 서버 전용 | 12 | FE 직접 호출 금지 |
| 분석·후보 | 14, 15, 16, 18 | 세션/시작/조회/후보의 실제 응답, 후보 검산과 첫 발표 완료 조건 및 모델 활성화 여부 확인 |
| 질문 | 17 | 병합된 질문 구현: 검산된 추가 현금 확보액·공통 변동생활비·두지 추가 투자액·위비 상환일·두지 조건부 소비 절감 질문 부분 구현. 최종 실제 모델·DEV 검증 전 Mock과 실제 결과 구분 |
| 조회 | 24~27 | #97/#99 변경 이력 및 [조회 구현 경계](DASHBOARD_IMPLEMENTATION.md) 확인. 최초 홈·캘린더·이력·영구 상세와 적용/실행 이후 조회의 실제 범위를 구분 |
| 선택형 의견·선택·수정·적용·승인·실행 | 19~23, 29~32 | 최신 Controller/DTO, 관련 PR 및 통합 테스트로 연동 가능 여부 확인. 미연동 부분만 Mock 유지 |
| 폐기 | 06 | 호출 금지 |

- OpenAPI의 `x-contract-status`와 API 카탈로그는 기록된 계약/구현 상태를 찾기 위한 출발점이다. 최신 코드·PR·실제 응답과 불일치하면 확인하여 공유하고 문서를 갱신한다.
- `Run.opinions`은 #90 병합 계약에서 필수 배열이다. 미요청은 빈 배열. 실제 DEV 검증 전 구버전 응답 누락은 빈 배열로 안전하게 표시한다.
- `Issue.shortfallKrw`는 검증된 필수액이 선택 원금을 초과할 때만 `BLOCKED / INSUFFICIENT_FUNDS`에 포함하도록 #24 후속 병합 계약에서 연결한다. 미확인/조회 실패는 부족액으로 표시하지 않는다. 최종 CI·DEV 확인 전 FE가 실제 지원을 가정하거나 부족액을 임의 계산하지 않는다.
- 자동 처리 예정분은 KEEP으로 별도 직접 실행하지 않는다. 직접 거래의 ESTIMATED/CONDITIONAL은 계획 검산이며 실행 가능 확정이 아니다.
- 분석 `runId`와 최종 적용 후 `planId`를 구분한다. 이미 확정된 같은 급여 재분석/재적용 금지. 고객 요청 상대 의견만 생성하는 목표 계약과 실제 구현의 차이를 확인한다.
- 합성 정상 성공 JSON은 UI 전용. P01~P05의 독립 회귀 및 최신 CI, 실제 DEV 배포 결과는 각각 확인한다.

## 목차

0. [빠른 시작 — 내 담당 이슈부터 확인](#0-빠른-시작)
1. [개발 시작 전에 확인할 것](#1-개발-시작-전에-확인할-것)
2. [프론트 실행 및 Mock 사용 방법](#2-프론트-실행-및-mock-사용-방법)
3. [전체 화면 흐름과 API](#3-전체-화면-흐름과-api)
4. [화면별 구현 방법](#4-화면별-구현-방법)
5. [API 응답을 읽는 방법](#5-api-응답을-읽는-방법)
6. [공통 처리 규칙 및 예외 상황](#6-공통-처리-규칙-및-예외-상황)
7. [개발 완료 전 체크리스트](#7-개발-완료-전-체크리스트)
8. [AI를 활용한 개발 방법](#8-ai를-활용한-개발-방법)

---

## 0. 빠른 시작

문서 전체를 한 번에 이해할 필요는 없습니다. 먼저 아래 표에서 자신의 담당 이슈와 화면별 가이드를 찾아보세요. 공통으로 [2장](#2-프론트-실행-및-mock-사용-방법)과 [5~7장](#5-api-응답을-읽는-방법)을 확인하면 됩니다.

| 담당 | 맡은 화면·기능 | 관련 가이드 |
| --- | --- | --- |
| 신영 | 기존 로그인·은행 홈·메뉴·약관 [#8](https://github.com/won-payday/frontend/issues/8), 동의서 오류 [#39](https://github.com/won-payday/frontend/issues/39) | [STEP 1](#step-1-로그인-및-서비스-진입) · [STEP 2](#step-2-금융정보-연결) |
| 은비 | 서비스 소개·기관 연결 [#42](https://github.com/won-payday/frontend/issues/42), 자산·최초 설정 [#43](https://github.com/won-payday/frontend/issues/43) | [STEP 1](#step-1-로그인-및-서비스-진입) · [STEP 2](#step-2-금융정보-연결) · [STEP 3](#step-3-자산-조회-및-최초-설정) |
| 은비 | 대시보드·생활비·캘린더·이력 [#9](https://github.com/won-payday/frontend/issues/9), 시연 초기화 [#35](https://github.com/won-payday/frontend/issues/35) | [STEP 10](#step-10-대시보드캘린더배분-이력) |
| 낙준 | 공통 UI/API 기반 [#7](https://github.com/won-payday/frontend/issues/7), 급여 확인·원금 [#26](https://github.com/won-payday/frontend/issues/26), 분석·질문 [#10](https://github.com/won-payday/frontend/issues/10), 클릭형 회의 [#44](https://github.com/won-payday/frontend/issues/44) | [STEP 4](#step-4-급여-확인-및-배분할-금액-선택) ~ [STEP 6](#step-6-푸딩위비두지-회의) |
| 낙준 | 선택·수정·적용 [#45](https://github.com/won-payday/frontend/issues/45), 승인·모의 실행 [#27](https://github.com/won-payday/frontend/issues/27) | [STEP 7](#step-7-배분안-비교-및-선택) ~ [STEP 9](#step-9-최종-적용-고객-승인-및-모의-실행) |
| 루비 · 프론트 공통 | 개발/배포 환경 [#6](https://github.com/won-payday/frontend/issues/6), 전체 연동 [#28](https://github.com/won-payday/frontend/issues/28) | [2장](#2-프론트-실행-및-mock-사용-방법), [7장](#7-개발-완료-전-체크리스트) |

### 어떤 순서로 작업하나요?

1. **담당 이슈 읽기** — 어떤 화면을 만들고 어디로 연결하는지 확인합니다.
2. **기존 코드와 브랜치 확인** — [frontend 저장소](https://github.com/won-payday/frontend)에서 기존 화면·공통 컴포넌트와 관련 PR을 찾아 재사용합니다. 새 작업은 최신 develop 기준 이슈별 브랜치에서 진행합니다.
3. **Mock으로 화면 만들기** — API를 기다리지 않고 명세에 맞는 가상 응답으로 정상·로딩·실패 화면을 먼저 구현합니다.
4. **실제 API 연결** — 담당 API의 구현 및 DEV 호출 가능 여부를 확인하고 실제 요청·응답으로 검증합니다.
5. **테스트·커밋·푸시·PR** — [7장](#7-개발-완료-전-체크리스트)을 확인하고 develop 대상 PR을 생성합니다. 진행 중이면 Draft PR도 가능합니다. 완료 여부 및 Mock/실제 연동 상태를 PR에 기록합니다.

| 일정 | 각 팀원이 해야 할 일 |
| --- | --- |
| 12/3 | 공용 DEV에서 Mock으로 전체 화면 흐름을 실제 클릭해 검증 |
| 12/4 | 호출 가능한 실제 API의 요청·응답과 정상/실패 화면 확인. 미구현 API는 Mock 유지 및 연동 대기로 기록 |

다른 팀원의 화면이 아직 완성되지 않아도 자신의 화면은 Mock으로 먼저 구현할 수 있습니다. 화면 주소(라우트), 전달할 데이터, 공통 UI·API 요청 함수·Mock 연결 방식은 [#7](https://github.com/won-payday/frontend/issues/7) 담당자와 맞춰 주세요.

### API가 지금 연결 가능한지 어떻게 알 수 있나요?

| 단계 | 의미 | 프론트에서 할 일 |
| --- | --- | --- |
| 명세 확인 | 요청과 응답 형식이 문서에 있음 | 문서를 바탕으로 Mock 제작 |
| 검토안 / 구현 중 | API 계약이나 코드가 아직 검토 중임 | 실제 연동 대기 표시. 임의 계약 금지 |
| 코드 구현 | 기능 코드가 저장소에 있음 | 배포·접속 환경 확인. 구현만으로 실제 연동 완료 아님 |
| 실제 DEV 확인 | DEV에서 실제 요청과 응답을 확인함 | 정상/오류 화면 및 결과를 기록 |

각 API의 현재 상태는 아래 STEP의 관련 백엔드 이슈, [팀 논의 사항](DECISIONS.md) 및 실제 DEV 응답으로 확인하세요. **목표 계약을 실제 호출 성공으로 간주하지 않습니다.** 자세한 연동 결과는 [#28](https://github.com/won-payday/frontend/issues/28)에 기록합니다.

---

## 1. 개발 시작 전에 확인할 것

### 어떤 문서를 봐야 하나요?

| 자료 | 언제 보면 되나요? |
| --- | --- |
| 최종 기획안 (12/02) | **최우선:** 화면 기능·서비스 동작이 무엇인지 확인할 때 |
| 독립 검산 시나리오 | 실제 시연의 금융 기대값을 확인할 때 |
| [프론트엔드 담당 이슈](https://github.com/won-payday/frontend/issues) | 내가 만들 화면·작업 순서·완료 조건을 확인할 때 |
| 이 문서 | 각 화면에서 호출할 API와 데이터 흐름을 확인할 때 |
| 구글 산출물 3-3. API 명세서 | 이전 API ID를 참고할 때(최신 GitHub 검토안과의 재대조 필요) |
| [상세 API 명세 (OpenAPI)](openapi.yaml) | 요청·응답 필드, 자료형, 필수 입력, 오류를 정확하게 확인할 때 |
| [화면 테스트용 Mock JSON](examples/README.md) | 백엔드 없이 화면에 데이터를 표시하는 테스트를 할 때 |
| [금융 데이터 Seed v2.1](https://github.com/won-payday/backend/tree/86debdae2df12c187e3076b14fdf2c0dbbbd277e/docs/seed/v2.1) | 개발·시연에 사용하는 금융 데이터의 원본과 출처를 확인할 때 |
| [팀 논의 사항](DECISIONS.md) | 아직 결정되지 않은 화면 동작을 확인할 때 |

**기능·정책은 12/2 최신 노션 기획안, 시연의 기대값은 독립 검산 시나리오, 원천 금융 데이터는 구축한 Seed**를 기준으로 합니다. 예전 기능 명세와 기획안이 다르면 최신 기획을 따릅니다. API의 정확한 필드명과 타입은 OpenAPI를 참고하고, 차이가 발견되면 임의로 변경하지 말고 백엔드 담당자와 공유해 주세요.

### API란 무엇인가요?

API는 프론트 화면과 백엔드 서버가 정보를 주고받는 약속입니다. 예를 들어 자산 화면을 열면 프론트가 자산을 요청하고, 백엔드가 고객의 데이터를 조회·검증해 JSON으로 돌려줍니다. 화면은 그 결과를 금액·그래프로 보여줍니다.

```mermaid
sequenceDiagram
    participant U as 고객
    participant F as 프론트 화면
    participant B as 백엔드
    participant D as DB
    U->>F: 자산 화면 열기
    F->>B: GET /api/v1/assets
    B->>D: 고객 금융정보 조회
    D-->>B: 계좌 및 보유 상품
    B-->>F: JSON 응답
    F-->>U: 금액·그래프 표시
```

| 용어 | 쉽게 이해하기 |
| --- | --- |
| API | 서버에 정보를 요청하거나 전달하는 통신 창구 |
| GET | 정보 가져오기 |
| POST | 새로운 작업 요청하기 (예: 분석 시작) |
| PUT / PATCH | 정보 저장·변경하기 (PATCH는 일부 변경) |
| DELETE | 기존 정보·임시 작업 삭제하기 |
| JSON | 화면과 서버가 주고받는 데이터 형식 |
| Mock | 실제 서버 없이 화면을 개발할 때 사용하는 가상 응답 |
| Axios | 서버에 API 요청을 보내는 자바스크립트 라이브러리 |
| HTTP 상태 코드 | 요청의 결과를 나타내는 번호 (예: 200, 202, 409) |
| 토큰(accessToken) | 로그인한 사용자임을 확인할 수 있는 값. 외부에 노출하지 않습니다. |
| 폴링(polling) | 일정 간격으로 서버에 진행 상태를 다시 묻는 방식 |
| 멱등 키(Idempotency-Key) | 같은 작업을 중복 처리하지 않도록 사용하는 요청 식별값 |
| 세션·TTL | 임시 분석 작업과 그 유효기간 |
| ID·버전 | 어떤 데이터인지, 어느 시점의 데이터인지 구분하는 값 |
| VALID / READY | VALID는 후보 검증 통과, READY는 해당 단계의 준비 완료. 실행 여부는 해당 API의 조건을 확인합니다. |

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

**Mock JSON은 화면과 호출 구조 테스트용**입니다. P01 미검증 후보는 실제 API-18 성공 응답이 아니므로 선택·승인·실행 테스트에 사용하지 않습니다. 성공 흐름은 [contract-success.json](examples/contract-success.json)의 합성 데이터만 사용하세요. DB에 넣거나 실제 AI를 실행할 필요는 없습니다.

1. [예시 파일 목록](examples/README.md)에서 만들 화면에 해당하는 JSON을 찾습니다.
2. 응답의 `data` 안에 있는 값을 화면에 표시하고 로딩·미확인·오류 상태도 함께 만듭니다.
3. API 호출과 UI 표시를 분리해 두면 실제 서버가 구현됐을 때 JSON 대신 API 응답을 사용할 수 있습니다.

현재 프론트 저장소의 MSW(가짜 API 응답을 만드는 테스트 도구)는 **테스트에서만 활성화**됩니다. `npm run dev`만 실행한다고 실제 화면에 Mock API가 자동 연결되지는 않습니다. 화면 개발 중에는 JSON을 컴포넌트 테스트에 사용하거나 별도 로컬 테스트용 데이터 연결을 준비하세요. 개발용 Mock 모드를 앱에 추가할 경우 실제 API 모드와 분리하고 배포에 포함되지 않도록 팀과 협의합니다. [프론트 테스트 가이드](https://github.com/won-payday/frontend/blob/develop/docs/testing.md)

#### 예시: Mock 데이터를 화면에 표시하기

기존 공통 UI를 사용하는 자산 카드의 구조 예시입니다. 실제 타입·파일 위치와 응답 필드는 `openapi.yaml` 및 `assets.json`을 확인하세요. 다음 예시는 API 계약이 아닌 화면 데이터 연결 방법의 설명입니다.

```tsx
// 프론트 화면에 전달하는 표시용 데이터 예시입니다.
type AssetViewProps = { amountKrw: number | null };

function AssetSummary({ amountKrw }: AssetViewProps) {
  return (
    <p>{amountKrw === null
      ? '자산 정보를 확인하고 있어요'
      : amountKrw.toLocaleString('ko-KR') + '원'}</p>
  );
}

// 1. 화면 테스트: 가상 데이터로 먼저 표시
<AssetSummary amountKrw={1000000} />;
// 2. 실제 API 연동: 서버 응답에서 변환한 값으로 같은 컴포넌트 사용
```

실제 앱에서는 공통 Money 컴포넌트와 기존 포맷 함수를 우선 사용합니다. 위 금액은 화면 연결만 설명하는 예시이며 시연 값이 아닙니다.

- 실제 응답과 동일한 타입·필드를 사용하는 Mock을 만들고 화면 표시와 데이터 공급 코드를 분리합니다.
- P01 미검증 후보·수정안·실행 차단 예시는 오류/제한 화면용입니다. 정상 선택→승인→실행은 [contract-success.json](examples/contract-success.json)의 합성 성공 계약을 사용합니다.
- 브라우저에서 보이는 DEV Mock 시연을 위해 필요한 데이터 공급 모드는 [#7](https://github.com/won-payday/frontend/issues/7) 담당자와 통일합니다. 기존 테스트 전용 MSW가 자동 활성화된다고 가정하지 않습니다. 실제 연결 모드와 구별하고 운영 모드에 Mock이 섞이지 않도록 합니다.

### 2-3. 우리가 사용하는 시연 고객 데이터

기획안의 숫자는 설명용 가상 예시입니다. **실제 금융 시연 기대값은 독립 검산 시나리오**, 원천 자료는 기존 구축 데이터인 [Seed v2.1의 P01](https://github.com/won-payday/backend/blob/9a7edcf8d74fa31a3624f6e5f3481a761ff2f1cd/docs/seed/v2.1/customer/customer_seed.json)을 참고합니다. 화면용 합성 성공 응답과 구분합니다. #88의 정상 시연 5인 원천과 독립 검산을 기준으로 예시를 갱신했습니다. 단, 다음 급여일 12/24는 새 급여일 규칙(직전 영업일)에 따른 값으로 새 정책 독립 검산 전이며, 기존 독립 검산은 12/25 기준입니다.

| 항목 | P01 원천 기준 |
| --- | ---: |
| 데이터 기준일 / 다음 급여일 | 2026-11-25 / 2026-12-24 (새 규칙; 과거 독립 검산은 12/25) |
| 이번 월급 | 3,200,000원 |
| 급여 계좌 잔액 | 3,450,000원 |
| 기타 은행 계좌 잔액 | 5,350,000원 |
| 기존 생활비 기준액 | 1,250,000원 |
| 대출 상환 예정액 | 500,000원 |
| 유지 예정 적금 | 300,000원 |
| 입금 전 잔액(계산 제외) | 250,000원 |
| 필수 배분 합계 / 선택 예산 | 2,050,000원 / 1,150,000원 |
| 총 금융자산 / 대출 원금 잔액 | 23,200,000원 / 85,000,000원 |

[기초 금액 JSON](examples/p01-baseline.json)과 [원천 선별 JSON](examples/p01-source-facts.json)은 데이터를 확인하기 위한 참고 파일입니다. 화면 응답 JSON과 구조가 다르므로 API의 응답처럼 사용하지 않습니다.

> **중요:** 아직 최신 금융 계산과 AI 호출을 실행하지 않았습니다. 세 배분안은 P01을 이용한 화면 테스트 초안이며 선택·승인·실행할 수 없습니다. 생활비 계좌 선택, 알림 동의 등은 새로 고객이 설정할 내용이지 기존 P01의 확정값이 아닙니다. 시연 로그인 ID 목표는 PAYDAY, PAYDAY02~PAYDAY05입니다. 실제 활성화 전환 별도. Seed 계정은 비활성 상태이며 실제 로그인/온보딩은 별도 검증합니다. 성공 흐름 테스트는 별도의 명시적인 테스트용 가정으로 작성하고 실제 검증 결과와 섞지 않습니다.

---

## 3. 전체 화면 흐름과 API

API-28 등의 번호는 산출물에서 API를 찾기 위한 **식별 번호**입니다. 코드에는 실제 HTTP 메서드와 경로를 사용합니다.

```mermaid
flowchart TD
    A["로그인 · 서비스 진입"] --> B{"첫 이용 설정 완료?"}
    B -->|아니오| C["세 기관 연결 · 급여 설정 · 정기지출 확인"]
    C --> D["대시보드"]
    B -->|예| D
    D --> E["급여 입금 확인 · 배분할 금액 선택"]
    E --> F["AI 분석 및 필요한 질문"]
    F --> G{"세 후보 모두 VALID?"}
    G -->|아니오| X["실패 사유 · 재분석 또는 종료"]
    G -->|예| M["첫 발표 3개 → 선택 의견"]
    M --> H["배분안 비교 · 선택"]
    H --> I["선택 원안 확인 · 필요하면 수정"]
    I --> P["최종 적용 · 영구 ID 발급"]
    P --> J["고객 승인"]
    I -->|취소 또는 만료| D
    J --> K["실행 전 재확인 · 모의 실행"]
    K --> D
    D --> L["캘린더 · 배분 이력"]
```

| 순서 | 화면 | API 번호 |
| --- | --- | --- |
| 1 | 로그인 및 서비스 진입 | 28 → 01 |
| 2 | 금융기관 연결·정보 조회 | 02 → 03 → 04 |
| 3 | 자산 및 최초 설정 | 05 → 07 → 08~11 |
| 4 | 급여 확인 및 배분할 월급 선택 | 13 → 14 |
| 5 | AI 분석·추가 질문 | 15 → 16 ↔ 17 |
| 6 | 세 친구의 회의 | 16 |
| 7 | 세 가지 배분안 비교·선택 | 18 → 19 |
| 8 | 선택한 안 수정·비교 | 20 → 16 |
| 9 | 최종 적용 → 고객 승인·모의 실행 | 30 → 21 → 29 → 22 → 23 |
| 적용 전 취소 | 임시 분석 취소 | 31 |
| 10 | 대시보드·캘린더·배분 이력 | 24~27 |

API-12는 **모의 은행 서버가 급여 입금을 알리는 전용 API**입니다. 프론트에서 직접 호출하지 않습니다. API-06은 폐기되었으며 새 화면에서 호출하지 않습니다.

---

## 4. 화면별 구현 방법

각 STEP은 **무엇을 만들지 → 어떤 순서로 화면을 연결할지 → 어떤 API를 사용할지 → 무엇을 테스트할지** 순서로 읽으면 됩니다. 자세한 필드와 예외 처리 조건도 빠뜨리지 말고 확인해 주세요.

아래 경로는 공통 주소 `/api/v1`을 제외한 상대 경로입니다. `{planId}` 같은 중괄호 부분에는 이전 API가 실제로 반환한 ID를 넣습니다.

### STEP 1. 로그인 및 서비스 진입

**담당 이슈:** [#8](https://github.com/won-payday/frontend/issues/8) · [#39](https://github.com/won-payday/frontend/issues/39) · [#42](https://github.com/won-payday/frontend/issues/42)

**화면 흐름:** 기존 로그인 화면 → 은행 홈/메뉴 → 서비스 소개 → 약관/기관 연결 또는 설정/대시보드 진입. 기존 PR #33 화면을 재사용하고 동의서 오류는 PR #40을 확인합니다.

**공통 헤더·홈 이동 (FE [PR #60](https://github.com/won-payday/frontend/pull/60)):** 왼쪽 화살표는 이전 화면, 오른쪽 집 아이콘은 우리WON뱅킹 홈(`/`)으로 이동합니다. 홈 이동은 화면 전환이므로 로그아웃·토큰 삭제·설정 초기화·분석 취소를 하지 않습니다. 유효 JWT 유지, 만료/인증 실패는 기존 401 처리. 재진입 시 API-01의 `next`/`completed`를 확인합니다. 미완료 분석을 어느 화면부터 이어갈지는 별도 합의 사항이며 `Entry`에 신규 필드를 추가하지 않습니다.

**완료 전 확인:** 로그인 성공/실패, 유효하지 않은 동의서 주소, 서버가 지정한 다음 단계, 로그인 만료를 확인합니다.


| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| ID·비밀번호 입력 후 로그인 | API-28 · `POST /auth/login` | `accessToken`, `user` |
| 로그인 후 서비스 진입 | API-01 · `GET /entry` | `next`, `completed` |

이메일 입력란은 필요 없습니다. 로그인 ID(`loginId`)는 대문자 영문·숫자 1~10자입니다(#15 코드 반영). 소문자, 공백, 이메일, 11자 이상은 400이며 서버에서 자동 변환하지 않습니다. FE PR #60의 대문자·숫자 입력 정책과 일치합니다. 시연 ID는 PAYDAY 및 PAYDAY02~PAYDAY05이며 원래 P01~P05 내부 고객 ID를 유지합니다. 실제 계정 활성화·배포 확인 후 API-28에 연결합니다. 미등록 ID·잘못된 비밀번호·비활성 계정 모두 동일한 401 INVALID_CREDENTIALS로 안내합니다. 비밀번호는 API에서 1~128자 형식 검증을 하며 raw BCrypt의 72 UTF-8 바이트를 넘으면 절사하지 않고 인증 실패 처리합니다. 브라우저는 공통 apiClient의 의도 헤더 및 서버 HttpOnly 쿠키를 사용합니다(Cookie 응답 accessToken=null, JWT 유효기간 3600초, 갱신 API 미구현). 기존 비브라우저 Bearer도 유지합니다. GET /auth/session으로 새로고침 인증 확인, POST /auth/logout으로 쿠키 삭제. [인증 계약](BROWSER_SESSION.md). 보호 API의 401이면 인증 상태를 정리하고 로그인으로 이동합니다. 서비스 소개(인트로) 화면은 서버 응답과 관계없이 프론트가 항상 먼저 보여줍니다. 이후 서버의 `next`에 따라 CONNECT(기관 연결), SETTINGS(최초 설정), DASHBOARD(대시보드)로 이동합니다. **API 변경(12/02):** `next`에서 `INTRO` 값이 제거됐습니다.

**#15 구현 범위:** 초기 API-01은 유효한 세 기관 연결이 확인되지 않으면 CONNECT, 세 연결이 확인되면 SETTINGS/completed=false입니다. #17/#18 이후에는 유효한 조회와 필수 설정·정기지출 확인, 모호한 거래 확인이 끝나고 API-11 완료 증빙이 유효할 때만 DASHBOARD/completed=true입니다. P01 활성화는 #70의 승인 절차가 필요하며, 초기 Seed 그대로는 로그인할 수 없습니다. API 경로·응답 필드는 기존 명세 그대로입니다.

### STEP 2. 금융정보 연결

**담당 이슈:** [#8](https://github.com/won-payday/frontend/issues/8) · [#42](https://github.com/won-payday/frontend/issues/42)

**화면 흐름:** 서비스 이용약관과 기관별 동의 확인 → 세 기관의 유효 동의 번호 받기 → 금융정보 조회 → 조회 결과 확인. 동의했다고 조회까지 성공한 것은 아닙니다.

**완료 전 확인:** 모두 성공/미보유일 때만 다음으로 이동하고, 일부 실패·동의 철회·재조회 화면을 확인합니다.

**#16 검토안:** [모의 연결·조회 구현 가이드](MYDATA_IMPLEMENTATION.md)의 동의 범위 매핑과 API-04의 15개 조회 식별자를 확인하세요. 공유 DEV 활성화·검증은 별도입니다. 활성화 시 필수 동의·조회 완료 후 SETTINGS로 이동합니다. #17/#18 검토안에서는 명시적인 설정 완료 증빙이 유효할 때만 DASHBOARD로 이동합니다.

| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 기관별 연결 동의 또는 거절 | API-02 · `POST /consents` | `consentId`, `active` |
| 동의한 기관의 데이터 불러오기 | API-03 · `POST /syncs` | `syncId` |
| 조회 완료 여부 확인 | API-04 · `GET /syncs/{syncId}` | `state`, `scopes` |

은행·카드·증권 세 기관 모두 유효한 동의와 연결이 필요합니다. 만료·철회·미연결 기관이 있으면 다시 연결하도록 안내합니다. 미연결·조회 실패를 보유 자산 0원으로 표시하지 않습니다. API-03 최초 조회는 consentIds를 전달하고, 실패 범위만 재조회할 때는 이전 retryOfSyncId와 retryScopes를 함께 보냅니다. 신규 접수 202, 동일 키/본문 재전송 200은 기존 접수 결과이며 조회 완료는 API-04로 확인합니다. 새 재조회에는 새 멱등 키를 사용합니다. retryScopes는 API-04의 실패 식별자만 사용하며 API-05의 자산 scope는 사용할 수 없습니다. consentIds는 세 기관의 전체 필수 범위에 대한 유효 ID 3개입니다. 일부 범위 승인 시 API-02 active=true여도 필수 조회는 불가능하므로 해당 기관 전체 필수 범위를 새 키로 다시 동의해야 합니다. 다른 고객의 조회 ID는 404(COMMON_404)로 처리합니다. 같은 재조회 체인의 유효한 성공 범위는 유지되므로 API-04 누적 상태를 확인하고 세 기관 필수 범위 완료 후 STEP 3의 설정과 지출 확인을 진행한 다음 API-11을 호출합니다.

**동의·조회 오류 처리 (HTTP 상태와 error.code를 함께 확인)**

| 오류 코드 | 발생 상황 | 프론트 처리 |
| --- | --- | --- |
| `CONSENT_REQUIRED` (409) | API-03/04/05/07~11: 동의가 없거나 범위 부족·만료·철회·교체 | 연결 화면으로 이동. 해당 기관의 전체 필수 범위에 새로 동의하고, 유효한 세 consentId를 모아 조회를 시작합니다. |
| `SYNC_CONFLICT` (409) | API-03: 최신이 아닌 재조회 부모, 이전 성공 범위의 원천 변경. API-05: 자산 조회 중 원천 변경 | 기존 결과를 확정하지 않습니다. 아래의 재조회 절차를 이용합니다. |
| `SETUP_INCOMPLETE` (409) | API-07~11: 유효 조회 또는 필수 최초 설정 완료 근거 부족 | API-01로 진입 상태를 다시 확인하고 연결/조회 또는 급여·생활비 계좌·정기지출 확인 단계로 돌아갑니다. 완료되지 않은 상태는 완료로 표시하지 않습니다. |
| `IDEMPOTENCY_CONFLICT` (409) | API-02/03: 동일 키에 다른 요청 내용 | 원래 요청을 확인합니다. 의도적으로 새 요청을 보낼 때만 새 키를 생성합니다. |
| `INVALID_SCOPE` (422) | API-02/03: 허용되지 않은 동의/조회 범위 또는 약관 | 동의/조회 범위와 약관 버전을 확인합니다. |
| `PAYDAY_TEMPORARILY_UNAVAILABLE` (503) | 모의 조회 정책 비활성·미설정 또는 일시 장애 | 연결 실패 안내. DEV 활성화 여부를 담당자에게 확인하고, 빈 자산이나 완료로 표시하지 않습니다. |

**SYNC_CONFLICT 재조회 방법**

1. API-03의 부모 그룹이 오래된 경우 알고 있는 최신 본인 syncId로 API-04를 호출합니다. 유효한 성공 근거가 유지되고 실패/부분/미확인 범위만 남았다면 최신 부모와 해당 retryScopes를 사용해 새 멱등 키로 재조회합니다.
2. 이전 성공 범위의 원천이 바뀌었거나 최신 그룹을 확인할 수 없는 경우에는 현재 유효한 세 consentId로 `POST /syncs` 최초 조회를 새 Idempotency-Key로 접수합니다. 이때 retryOfSyncId와 retryScopes는 보내지 않습니다. API-05의 SYNC_CONFLICT도 이 절차를 사용합니다.
3. 반환된 새 syncId로 API-04를 조회합니다. 세 기관 필수 범위가 모두 SUCCESS/EMPTY로 완료되면 API-05를 다시 호출하고 설정 단계로 이어갑니다. PARTIAL/FAILED/UNKNOWN/NOT_CONNECTED는 정상 완료나 0원으로 처리하지 않습니다. 동의가 무효라면 먼저 동의부터 다시 진행합니다.

### STEP 3. 자산 조회 및 최초 설정

**담당 이슈:** [#43](https://github.com/won-payday/frontend/issues/43)

**화면 흐름:** 자산·상품·위험등급 보기 → 목적이 모호한 거래 확인 → 급여 계좌·급여일과 정기지출을 한 화면에서 수정 → 최초 설정 완료.

**완료 전 확인:** 숫자 투자 점수 미노출, 금액 0과 미확인 구분, 정기지출 수정 및 추가, 서버 완료 응답 후 대시보드 이동을 확인합니다.


| 화면·행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 자산 현황 | API-05 · `GET /assets` | `accounts`, `holdings`, `groups`, `currentScore`, `scoreDistribution` |
| 급여·생활비 계좌, 회사, 급여일, 알림 설정 | API-07 · `PUT /settings/payroll` | 저장된 계좌·급여 설정 |
| 정기지출 목록 확인 | API-08 · `GET /expenses` | `schedules`, `needsClassification` |
| 정기지출 수정 | API-09 · `PATCH /expenses` | 변경된 정기지출 목록 |
| 분류가 불확실한 거래 확인 | API-10 · `PUT /transactions/{transactionId}/classification` | 확정된 `category` |
| 설정 완료 | API-11 · `POST /onboarding/complete` | `next`, `completed` |

최신 기획안에 따라 내부 구성 점수(1~6)는 **고객에게 숫자로 노출하지 않고 안정적인 투자~공격적인 투자 사이의 위치 막대와 기준일로 표시**합니다. 보유 상품과 위험등급 기준표는 각각 펼쳐 볼 수 있게 하고, 급여통장을 포함한 현금성 자산·저축·투자·대출(빨강)을 구분합니다. 목표 점수 입력 및 비교는 제외합니다. 거래 목적이 모호하면 고객 확인을 요청하고 ‘잘 모르겠어요’는 예측에서 제외하되 실제 거래 기록은 보존합니다. 급여·정기지출을 한 화면에서 확인하고 날짜·금액 수정 및 기존 분류/기타 지출 추가를 지원합니다. **API 변경(값 채움, #56):** 기존 필드와 타입은 유지하지만 `currentScore`, `classifiedKrw`, `unclassifiedKrw`, `excludedKrw`, `scoreDistribution`, `scorePolicyVersion`에 조회·검산된 값이 반환될 수 있습니다. `currentScore=null`이면 **'구성 지표 확인 중'**으로 표시합니다(조회·기준시각·합계 미확정 또는 분류액 0원). 0점이나 투자성향 미설정으로 표시하지 않습니다. 금액의 `null`은 미확인, `0`은 확인된 0원입니다. 미분류액·제외액은 분류 분모에 합산하지 않고, `scoreDistribution=[]`는 임의 점수/분포로 보완하지 않습니다. 가정 매수(`isExecution=false`) 행은 실제 `holdings`와 투자 합계에서 제외됩니다. 기존 P01 Seed에는 해당 행이 없어 원천 금융자산 합계는 유지됩니다. 급여·생활비 계좌는 조회된 고객 계좌에서 선택합니다. 실제 조회·설정 전 값을 임의로 정하지 않습니다. API-11에서 세 기관 연결·조회 및 필수 설정을 확인한 뒤 completed=true일 때만 대시보드로 이동합니다.

**API-05 최초 설정 급여 추천 (병합된 급여 추천):** 조회 응답의 `data.payrollRecommendation`은 확인된 최근 반복 급여에 기반한 조회 전용 추천입니다. 예: 11/25 합성 P01 `{"salaryAccountRef":"P01-B001","employer":"모의회사 P01","payday":25,"sampleCount":4}`. 날짜별 초기 Seed에서는 각 실제 시연 급여일(7/8/10일)을 사용합니다. 기존 `accounts[].isSalaryAccount`는 저장된 설정 표시로 유지합니다.

- 최초 설정 화면에서는 추천의 `salaryAccountRef`와 동일한 `accounts[].accountRef`로 급여 계좌를 기본 선택합니다. `label`은 계좌명, `maskedNumber`는 마스킹된 끝 네 자리(예: `****4821`, UI '우리 급여통장 · 4821')이며 null이면 번호를 표시하지 않습니다. 현재 이름·끝자리는 합성 시연 표시값입니다.
- `employer`, `payday`가 null이면 해당 입력을 비워 두고 고객이 입력합니다. 추천 자체가 null/생략되면 기존 직접 선택·입력 흐름을 유지합니다. 저장된 설정이나 고객이 이미 편집한 입력을 추천값으로 덮어쓰지 않습니다.
- 고객이 확인/수정한 급여·생활비 계좌, 회사명, 급여일, 알림 여부만 기존 API-07에 보냅니다. 추천은 자동 저장하지 않고 실제 급여 판정·잔액·배분에 영향을 주지 않습니다. 이 필드는 #123 PR 병합 및 최신 로컬/DEV 확인 후 연결합니다.

**API-05 만기 조회 정보 (12/04):** `accounts[].maturity`는 `{"date":"2027-01-05","amount":null,"payoutDate":null}`처럼 제공될 수 있습니다. P01 실제 합성 원천의 계약 만기일이며 지급액·일자는 미확인입니다. 기존 화면의 하드코딩된 만기금 예시를 실제 조회값으로 간주하지 않습니다. `amount`의 null을 0원으로 표시하지 않고, 계약 만기일과 지급일을 구분합니다.

**API 변경(#56, 12/02 기준):**
- **점수에 들어가는 돈:** 입출금 통장(급여·생활비 통장 포함)은 모두 구성 지표에서 빠지고 `excludedKrw`에 합산됩니다. 예적금, 증권 예수금, 투자상품만 `classifiedKrw`/`unclassifiedKrw`에 들어갑니다.
- **계좌 위험등급:** `accounts[]`에 `riskGrade`(1~6, 1이 가장 위험)와 `gradeSource`가 추가됐습니다. 입출금 통장·예적금·증권 예수금은 `riskGrade=6`, `gradeSource="PAYDAY_RULE"`입니다. 입출금 통장은 등급은 표시하지만 점수 계산에서는 제외됩니다. 마이너스 통장과 해지 상태 예적금은 `null`입니다. 대출은 `accounts`에 없으며 화면에서 '대상 외'로 표시합니다.
- **보유상품 위험등급:** `holdings[]`에 표시용 `riskGrade`가 추가됐습니다. `gradeSource`는 자유 문구가 아니라 다음 값 중 하나입니다.
  - `OFFICIAL`: 펀드·ETF의 공식 위험등급. `officialRiskGrade`에도 같은 값이 들어갑니다.
  - `PAYDAY_RULE`: 보통주(국내 5점=2등급, 해외 6점=1등급), 국고채(1점=6등급), 국내 회사채(신용등급표) 같은 서비스 자체 규칙. `officialRiskGrade=null`입니다.
  - `null`: 근거가 확인되지 않은 미분류 상품. `riskGrade`, `officialRiskGrade`, `internalScore`가 모두 `null`이며 '등급 확인 중'으로 표시합니다.
- 등급 기준표 화면은 `PAYDAY_RULE`이면 '페이데이 기준', `OFFICIAL`이면 '공식 등급'으로 출처를 구분해 주세요.

**#17/#18 연동 순서**
1. API-05의 실제 accountRef로 본인 급여·생활비 계좌를 선택합니다(동일 계좌 가능). 회사명·급여일(1~31일)·알림 여부를 API-07로 저장합니다. #93 코드에서는 `paydayShiftRule: "PREVIOUS_BUSINESS_DAY"`로 보내거나 생략하면 동일하게 저장합니다. 다른 값/명시 null은 400입니다. 휴일 선택 UI 대신 고정 안내를 유지하고, 실제 API 연결은 최신 Controller 및 DEV 배포·응답 확인 이후 진행합니다. `notifications`는 항상 포함하며 미동의는 `false`입니다. 타 고객 계좌는 404, 부적격 계좌는 422 ACCOUNT_INELIGIBLE입니다. [12/04 확정 계약 및 현재 연동 기준](DECISIONS.md#1204-확정-계약) 참조.
2. API-08이 반환한 scheduleId와 transactionId를 사용합니다(예시 JSON ID나 DB PK를 직접 만들지 않습니다). 미확인 정기 금액은 null이며 0원으로 표시하지 않습니다. '잘 모르겠어요'는 API-10 category=UNKNOWN; 원거래는 유지되고 예측에서만 제외합니다.
   - API-10은 거래별 `candidateCategories`를 선택지로 표시합니다. 고정 저축·투자, 대출, 중복 이체 분류도 서버가 제시하면 선택할 수 있습니다.
3. API-08의 `institutionSchedules`를 정기지출 위에 조회 전용으로 표시합니다. 해당 ID는 API-09에 보내지 않습니다. `schedules`의 생활비(LIVING)만 추가·수정합니다. `itemType`(세부 코드), `itemName`(항목명) 필수, `counterpartyLabel`(받는 분·거래처)은 선택이며 미입력은 `null`(화면에서 '미입력')입니다. 기존 일정을 수정할 때도 `counterpartyLabel` 생략·`null`·공백은 미입력으로 저장됩니다. 기존 거래처를 유지하려면 현재 값을 다시 보냅니다. 이전에 등록된 제한 목적의 고객 설정은 비활성화할 수 있습니다.
   - 신규 편집 선택지는 월세·관리비·도시가스·전기요금·수도요금·통신비·보험료·정기 생활비·생활비 기타(`LIVING`)입니다. 기타 생활비는 LIVING_OTHER로 등록합니다. 카드대금·적금 자동납입·증권계좌 정기이체·약정 원리금·저축투자 기타·대출상환 기타는 추가 선택지에서 제외합니다.
   - API-08 응답의 `itemType`은 세부 항목을 지정하지 않은 기존 데이터(시연 Seed의 월세·통신비 등)에서 null입니다. 이때는 `purpose` 그룹의 '기타'로 보여 주고, 고객이 저장하면 선택한 항목이 기록됩니다. 금융기관 원천 일정의 `counterpartyLabel`은 null입니다. 기존 `itemType=null` 일정의 비활성화는 `scheduleId`, `active:false`, `itemType:null`과 기존 조회값 그대로 전송합니다. 신규/활성 수정에는 세부 항목 필수이며 임의 분류는 금지합니다.
   - 사용자가 새로 같은 지출을 등록하는 것은 허용합니다(각각 계산). 새 등록은 새 키, 응답 유실에는 원래 키와 동일 내용. 같은 키에 다른 요청은 409 IDEMPOTENCY_CONFLICT입니다.
   - expectedProcessingDate와 certainty를 함께 표시합니다. 지정 날짜가 해당 월에 없으면 말일로 보정하며 휴일 규칙을 모르는데 실제 처리일로 확정하지 않습니다.
   - 422 INVALID_SCHEDULE: 항목·항목명·금액·납부일(1~31일)·결제계좌·목적을 확인하고 수정하도록 안내합니다. 409 EXPENSE_CONFLICT: 이미 납부/확보/적용된 고객 지급 건 또는 원천 상태를 확인합니다. 확정 분류의 다른 답변은 409 CLASSIFICATION_CONFLICT입니다.
4. 완료 버튼 직전에 API-08 최신 목록과 설정을 다시 확인한 후 API-11(새 Idempotency-Key)을 호출합니다. API-11은 서버 최신 상태 확인이며 조회 시점 지문을 받지 않습니다. 다른 탭의 변경으로 화면 목록이 달라질 수 있으므로 최신 상태를 다시 표시합니다. 성공한 경우에만 DASHBOARD/completed=true. 실제 설정·조회 그룹 변경 후는 다시 확인합니다. API-07에서 표시 회사명만 달라지고 정규화 매칭 토큰과 나머지 설정이 동일하면 기존 완료를 유지합니다. 실제 설정을 원래 값으로 되돌려도 이전 완료 키를 재사용하지 않습니다. API-08의 종료 원천 수정안(active=false, expectedProcessingDate=null)은 미래 지출로 표시하지 않으며 비활성화는 가능하고 재활성화는 차단됩니다. 409 SETUP_INCOMPLETE면 누락된 단계로, CONSENT_REQUIRED면 연결 화면으로, SYNC_CONFLICT면 STEP 2의 재조회 절차로 이동합니다.

**화면 테스트 자료:** [assets.json](examples/assets.json) (구성 지표 미확정 상태 예시; 정상 계산 응답도 별도로 확인), [expenses.json](examples/expenses.json)

구성 지표가 계산된 경우의 필드 표시 예시(가상의 형식 예시, P01 기대값 아님):

```json
{
  "currentScore": 1.5,
  "classifiedKrw": 200000,
  "unclassifiedKrw": 30000,
  "excludedKrw": 20000,
  "scoreDistribution": [{"score": 1, "amountKrw": 100000}, {"score": 2, "amountKrw": 100000}],
  "scorePolicyVersion": "PAYDAY_SCORE_20261201_REVIEW"
}
```

### STEP 4. 급여 확인 및 배분할 금액 선택

**담당 이슈:** [#26](https://github.com/won-payday/frontend/issues/26)

**화면 흐름:** 월급 알림 또는 대시보드 → 이번 실제 입금액과 최대 선택 가능액 확인 → 배분할 금액 입력 → 분석 번호(runId) 생성.

**완료 전 확인:** 0원·한도 초과·한도 미확인·중복 요청을 막고 기존 계획 유무를 표시합니다.


| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 급여 알림 또는 대시보드에서 급여 확인 | API-13 · `GET /salaries/{salaryId}` | `creditedDate`, `creditedAt`, `amountKrw`, `selectableMaxKrw`, `eligibility`, `existingPlanId` |
| 이번 월급 중 배분할 금액 확정 | API-14 · `POST /runs` | `runId`, `planVersion`, `principalKrw`, `expiresAt` |

12/08 팀 확정(#183, FE #136): 신규·기존 급여 모두 `principalKrw`는 200,000원 이상이며 `selectableMaxKrw` 이하여야 합니다. 양수 하한 미달은 HTTP 400 `BELOW_MIN_PRINCIPAL`(최소 배분 금액은 200,000원입니다.), 상한 초과는 기존 422 `EXCEEDS_AVAILABLE`입니다. 선택 상한이 20만원 미만이어도 API-13은 실제 한도를 반환하며 FE에서 입력 안내·버튼 비활성화합니다. 20만원 미만 구 세션의 API-16은 `NEEDS_REANALYSIS`/`BELOW_MIN_PRINCIPAL`(retryable=false), API-15 재개는 `STALE_VERSION`입니다. 새 요청 키와 유효 원금으로 API-14부터 재진입하고 이전 후보/작업을 재사용하지 않습니다. 추천 카드 조건은 아래 12/08 변경을 따르며 확정 계획·실행 이력은 그대로 유지합니다.

**#183 배포·롤백 메모:** 하한 미달 구 세션의 `NEEDS_REANALYSIS`는 조회 시 계산된 상태이며 DB 행에 영구 기록하지 않습니다. 구 버전은 소액 세션을 다시 허용할 수 있으므로 롤백 전 작업 유입을 멈추고 기존 소액 임시 세션의 만료 또는 새 키·유효 원금으로 API-14 교체 완료를 확인합니다. 구·신 WAS 혼용을 피하고 복구 후 FE·BE 원금 검증 정책을 다시 확인합니다. 확정 계획·승인·실행 이력은 그대로 보존하며 공유 DB를 초기화하지 않습니다.

등록 회사·급여일과 대조하여 서버가 급여로 확인한 입금만 대상으로 합니다. 월급 입금액과 실제로 선택 가능한 금액은 다를 수 있습니다. 고객은 일부만 선택할 수 있고, 나누지 않은 금액은 급여통장에 남고 생활비·선택 예산·배분 계산에는 반영하지 않습니다. 입금 전 잔액과 만기금 등 월급 외 유입도 제외합니다. 출장비·성과급·일반 송금·별도 목돈 등록·특별 지출 사전 입력은 이번 범위가 아닙니다. `selectableMaxKrw`가 null이면 한도를 모르는 상태입니다. 서버가 배분 가능 여부를 확인하기 전 승인 가능한 금액으로 표시하지 않습니다. 이미 적용 계획이 있으면 `existingPlanId`로 기존 계획을 확인합니다. `creditedDate`는 실제 입금 날짜, `creditedAt`은 필수 응답 키입니다. 원천 시각이 없으면 null입니다. OpenAPI의 P01 입력 기반 예시는 날짜만 제공된 경우이며, 합성 Seed에 들어 있는 모의 시각을 실제 은행 시각으로 표시하지 않습니다.

예를 들어 고객이 P01의 월급 전체를 배분하겠다고 선택하는 요청 형식은 다음과 같습니다. 실제 접수 가능 여부는 서버가 판단합니다.

```json
{
  "salaryId": "P01-SAL-20261125",
  "principalKrw": 3200000
}
```

API-14는 급여별 임시 분석 세션을 생성(201)하거나 같은 세션을 재사용(200)하고 Session.runId를 반환합니다. **적용 전에는 runId만, 적용 후에는 planId만 사용**합니다. Session.planVersion은 기존 적용 계획 업무 버전(최초 0)입니다. 영구 계획은 API-30에서만 생성됩니다.

### STEP 5. AI 분석 및 추가 질문

**담당 이슈:** [#10](https://github.com/won-payday/frontend/issues/10)

**화면 흐름:** 공통 분석 표시 → 필요한 질문을 한 화면에 하나씩 표시 → 세 친구의 독립 배분안 준비·검증 → 세 안 모두 검증 통과하면 회의 화면.

**완료 전 확인:** 접수와 완료 구분, 질문 선택/직접 입력/건너뛰기, 상태 변화, 세션 만료, 분석 실패·차단을 확인합니다.


| 고객 행동·상황 | 호출할 API | 응답에서 확인할 값 |
| --- | --- | --- |
| 분석 시작 버튼 | API-15 · `POST /runs/{runId}/start` | `runId`, `state`, `phase` |
| 분석 진행 화면 | API-16 · `GET /runs/{runId}` | `state`, `phase`, `currentQuestion`, `revision`, `factPackVersion`, `expiresAt` |
| 질문에 답변 또는 건너뛰기 | API-17 · `POST /runs/{runId}/questions/{questionId}/answers` | 갱신된 분석 정보 |

분석 시작 요청은 API-14가 반환한 `planVersion`을 `planVersion`으로 전달합니다. HTTP 202는 분석을 **접수했다**는 뜻이지 결과가 준비됐다는 뜻이 아닙니다. API-16으로 상태를 반복 조회합니다(폴링). 같은 분석 시작 버튼을 자동으로 반복 호출하지 않습니다.

| `state` 값 | 화면에서 처리할 내용 |
| --- | --- |
| `RUNNING` | 분석 중 표시. `phase`에 따라 진행 단계 변경 |
| `NEEDS_CALCULATION` | 백엔드 계산 중 표시 |
| `NEEDS_REANALYSIS` | 변경된 조건으로 다시 분석 중 표시 |
| `NEEDS_INPUT` | `currentQuestion`을 표시하고 고객 답변 대기 |
| `READY` | 분석 결과가 준비된 경우 API-18의 선택 가능 상태까지 확인한 후 후보 비교, 수정 분석이면 원안·수정안 비교 화면 |
| `BLOCKED` | 진행 불가 사유(`issues`) 표시 |
| `FAILED` | 실패 사유 표시. `issues[].retryable=true`이면 고객의 명시적 재시도 제공 |

**CALC 실패와 자료 차단 구분 (#103):** API-16의 `FAILED` + `AI_CALL_FAILED` + `retryable=true`는 추가 계산 한도 초과·반복·교정 실패 및 모델이 생성한 허용되지 않은 질문의 검증 실패 등을 포함합니다. 세션이 유효하고 고객이 재시도를 선택하면 같은 `runId`와 최신 `planVersion`/`revision`으로 API-15를 **새 멱등 키**로 호출하고 API-16 조회를 재개합니다. 이전 접수 응답 유실 확인은 동일 키를 재사용합니다. #105에서는 명시적인 새 키 재시도에 한해 종료된 CALC 단계의 한도를 초기화하고 다른 검증된 체크포인트·고객 답변을 보존합니다. 단순 작업권 교체와 동일 키 재전송은 종료된 계산을 다시 시작하지 않습니다. `BLOCKED` + `ANALYSIS_INPUTS_UNVERIFIED` + `retryable=false`는 자료 확인이 필요한 상태이므로 동일 분석의 자동 재시도를 제공하지 않습니다. 두 상태 모두 검증되지 않은 배분안을 표시·선택하지 않습니다.

진행 중에는 API-16으로 같은 runId를 조회하고 질문이 오면 답변을 기다립니다. 공통 사실 변경 또는 수정 미리보기로 revision/factPackVersion이 바뀌면 오래된 화면 응답과 후보를 폐기합니다. GET은 TTL을 연장하지 않습니다. expiresAt을 참고하되 만료 여부는 서버가 판단합니다. 404 RUN_NOT_AVAILABLE이면 기존 세션 사용을 중지하고 재분석을 안내합니다. 화면 이탈, 질문 대기 및 종료 상태에서는 불필요한 반복 조회를 중단합니다. 1~2초 간격은 초기 제안입니다.

**질문 화면:** 공통 분석 또는 질문을 만든 캐릭터의 질문을 한 번에 하나씩 보여줍니다(전체 질문은 여러 개 가능). 회의 중에는 고객에게 질문하지 않습니다. `currentQuestion.text`를 보여주고, `choices`를 선택 버튼으로 표시합니다. `allowDirectAmount`가 true일 때만 직접 금액 입력, `allowSkip`가 true일 때만 건너뛰기를 제공합니다. `requiresGlobalConfirmation`에 따라 전체 배분안에 적용할 조건인지 확인합니다.

합성 화면 예시에서 추가 현금 확보액을 고를 때 API-17에 보내는 JSON (화면용 금액이며 독립 금융 검산값이 아님):

```json
{
  "revision": 1,
  "factPackVersion": null,
  "answerType": "OPTION",
  "optionId": "cash-choice-a",
  "globalApplicationConfirmed": true
}
```

위의 버전과 선택지는 [question.json](examples/question.json)에 대응하는 예시입니다. 실제 요청은 방금 받은 분석의 revision·factPackVersion·questionId·optionId를 사용합니다. OPTION에는 optionId만, DIRECT_AMOUNT에는 amountKrw만 넣고, SKIP에는 둘 다 생략합니다. null로 대체하지 않습니다. 답변 후 같은 runId의 최신 revision/factPackVersion으로 상태를 다시 확인합니다.

#24 작업 브랜치에서 지원하는 질문은 필수 배정 후 추가 현금 확보액, 공통 변동생활비 계획의 두 관측 기준, 두지 추가 증권계좌 입금액, 위비 상환일 및 두지 조건부 소비 절감 선택입니다. 변동생활비는 이번 급여일부터 다음 급여일 전까지의 계좌·체크카드 변동 지출 전체(이미 사용한 금액 포함, 고정비·신용카드 청구 제외)이며 남은 필요액이 아닙니다. 공통 소비계획 질문은 OPTION/SKIP만 허용(allowDirectAmount=false)합니다. 두 선택지 모두 서버 검산 가능하고 필요한 생활비가 달라질 때만 질문합니다. 기존과 동일한 API-16/17 계약을 사용하고 질문 text와 choices 및 allowDirectAmount를 그대로 표시합니다. 선택지에는 서버가 부여한 optionId가 있고, DIRECT_AMOUNT는 allowDirectAmount=true인 경우에도 서버가 검산 가능한 원화 정수만 허용합니다. `100000.0` 또는 지수 표기 `1e5` 같은 JSON 부동소수점 표기는 거절하며 revision/factPackVersion도 정수 토큰을 사용합니다. 공통 추가 현금 금액이 확정된 후 같은 주제의 개인 질문은 표시하지 않습니다(공통 SKIP은 예외). 모델이 잘못된 질문을 생성해 실패하면 API-16 FAILED/AI_CALL_FAILED로 재시도 안내하며 고객 입력 오류와 구분합니다. 422 INVALID_ANSWER이면 입력/확인 여부를 점검하고 현재 질문을 유지합니다. 409 STALE_VERSION이면 최신 API-16을 조회합니다. 전체 조건 적용 시 globalApplicationConfirmed=true, 개인 선호는 false, SKIP에는 선택/금액 필드 없이 보냅니다. 같은 요청의 재전송은 같은 Idempotency-Key를 사용합니다. 전체 조건 변경으로 revision이 증가하면 이전 후보·CALC 체크포인트·개인 질문은 폐기하며 다른 주제의 공통 답변은 서버에서 보존 후 새 자료로 재검증합니다. 공통 소비계획의 SKIP은 기본 전망 및 revision 유지이며 0원 선택이 아닙니다. 실제 모델 활성화·병합·DEV 확인 전 자동 질문 동작을 가정하지 않습니다.

**화면 테스트 자료:** [running.json](examples/running.json), [question.json](examples/question.json), [blockedComparison.json](examples/blockedComparison.json)

### STEP 6. 푸딩·위비·두지 회의

**담당 이슈:** [#44](https://github.com/won-payday/frontend/issues/44)

**화면 흐름:** 세 후보 검증 → 푸딩·위비·두지 소개 3회 → 선택 가능. 고객이 상대 의견을 열 때만 반박·재반박 생성. 회의 중 금액·조건 고정.

**완료 전 확인:** 발언 순서, 중복 표시 방지, 다시 보기, 첫 발표 미완료의 선택 차단 및 의견 미요청·실패 시 선택 가능을 확인합니다.


프론트에서 AI를 직접 호출하지 않습니다. API-32 `POST /runs/{runId}/opinions`에 `candidateId`, `opponentRole`, `revision`, `factPackVersion`, `planVersion` 및 Idempotency-Key를 보냅니다. 신규 202, 동일 조합 200. API-16의 `opinions`와 `speeches`로 진행·결과를 표시합니다. develop에 구현되어 있으며 CI·실제 DEV 연동 전에는 Mock을 유지합니다.

- 세 발표 후 API-18의 유효한 후보 ID를 받으면 고객이 누른 상대에게만 POST합니다. 새 요청·실패 후 재시도는 새 멱등 키, 네트워크 응답 유실 재전송은 기존 키를 사용합니다.
- 202는 작업 접수이며 완료가 아닙니다. 200은 저장된 진행/완료/실패 상태 재사용입니다. `Link`의 API-16으로 조회하고 `opinions`에서 대상 candidateId + opponentRole을 찾습니다. `challengeMessageId`와 `replyMessageId`로 `speeches`를 결합합니다. 두 쌍이 동시에 진행되면 전역 seq 사이에 다른 발언이 들어갈 수 있으므로 인접 발언을 짝으로 가정하지 않습니다.
- `FAILED`는 해당 의견만 실패입니다. 이미 저장된 반박은 그대로 표시하고 새 키로 재반박만 재시도할 수 있습니다. 기존 분석/수정 상태와 API-18 후보를 유지합니다. 409 STALE_VERSION은 최신 상태 재조회, 404 RUN_NOT_AVAILABLE은 새 분석, 409 INVALID_CANDIDATE/422 INVALID_OPPONENT는 선택값 확인을 안내합니다. 초기 분석의 `AI_DISABLED`는 실제 모델 비활성 상태입니다. 이미 검산된 READY 후보의 API-32 의견은 모델 OFF 또는 예상된 공급자/응답 오류 때 서버 검산 논점으로 대체하여 완료할 수 있습니다. FE는 COMPLETED를 실제 AI 호출 성공으로 표시하지 않고 '의견 완료'로 표현합니다. 출처는 단계별 내부 저장 정보로 검증하며 REST 필드 변경은 없습니다. 금융/세션/작업권 오류는 그대로 실패 처리합니다.

- 선택·수정 비교 중(RUNNING/BLOCKED/FAILED)에도 검산 원본 후보의 의견을 요청할 수 있습니다. 매 요청마다 API-16의 최신 `revision`과 고정 원본 `factPackVersion`, `planVersion`을 사용하세요. 의견 작업권은 수정 revision과 독립이며 원본 후보 ID에 결합합니다. 이미 받은 발언/의견은 수정 상태와 관계없이 유지하고 `impact` 및 수정 오류를 별도 표시합니다. 수정 비교 중 다른 후보로 재선택은 기존 409 SELECTION_LOCKED를 유지합니다. 이전 revision의 의견 요청은 409 STALE_VERSION이며 최신 revision과 새 키로 같은 원본 조합을 재사용할 수 있습니다. #91 최종 적용은 기본 분석/수정 작업권만 차단하며, 독립 의견 생성 중에도 적용할 수 있습니다. 적용·취소 성공 이후 의견 폴링을 중단하고 늦은 응답은 폐기합니다.

| 응답 필드 | 화면에서의 의미 |
| --- | --- |
| `role` | PUDDING=푸딩, WIBEE=위비, DOOJI=두지 |
| `message` | 캐릭터가 말하는 내용 |
| `seq` | 발언 표시 순서 |
| `messageId` | 같은 발언 중복 표시 방지 |
| `stage` | 첫 입장(OPENING), 상대 입장 질문(CHALLENGE), 직전 질문 답변(REPLY) |

같은 자료 버전의 세 후보가 모두 VALID이면 푸딩→위비→두지 OPENING 3개 공개 후 선택 가능. 고객이 요청한 현재 안·상대 조합에 한해 CHALLENGE→REPLY, 같은 조합 재사용. 기본 7회, 의견 모델 ON 시 최대 19회(질문·계산·재시도 제외). OPENING 최대 90자, CHALLENGE/REPLY 최대 120자(공백·문장부호·줄바꿈 포함), 줄 수 제한 없음. `messageId` 중복 표시 방지, `seq` 순서. 의견 대상은 `Opinion.candidateId`, 상대는 `opponentRole`, 발언자는 `Speech.role`입니다. 첫 발표 완료 시 READY, 의견 상태는 별도로 관리합니다. 자료 버전 변경 시 이전 결과는 버립니다.

**화면 테스트 자료:** [meeting.json](examples/meeting.json)

### STEP 7. 배분안 비교 및 선택

**담당 이슈:** [#45](https://github.com/won-payday/frontend/issues/45)

**화면 흐름:** 첫 발표 3개 완료 후 서버가 선택을 허용하면 세 안 비교 → 한 친구 선택. 각 안은 고객이 고른 배분 원금 전액에 대한 독립적인 대안입니다.

**완료 전 확인:** 세 안 모두 VALID/selectable=true인지 확인하고 미검증 P01 후보를 선택 가능한 실제 응답으로 사용하지 않습니다.


| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| AI 분석 결과 보기 | API-18 · `GET /runs/{runId}/candidates` | `candidates` |
| 원하는 배분안 선택 | API-19 · `PUT /runs/{runId}/selection` | `selectedCandidateId`, `planVersion`, `runId` |

세 캐릭터의 배분안은 **각각 고객이 선택한 이번 배분 원금 전체에 대한 독립적인 제안**입니다. 세 안의 금액을 합치지 않고 각 카드 또는 그래프로 비교합니다.

| 후보의 필드 | 화면에서의 의미 |
| --- | --- |
| `lines` | 생활비·추가 여유금·필수 대출 상환·추가 상환·저축·투자 항목 |
| `advantages`, `drawbacks` | 모델이 작성하고 서버가 구조·검산 근거·수치·길이 및 별도 의미 검토를 확인한 장점·감수할 점. 실제 수익·우위 보장이 아닙니다. |
| `premises`, `finalReason` | 공통·역할별 검산 전제 및 실제 배정에 근거한 선택 이유. |
| `postDepositScore` | 입금 후 예상 구성의 내부 지표. 사용자에게 점수 숫자 대신 현재/예상 위치 등 기획안과 일치하는 표시를 사용합니다. 입출금 통장은 점수에서 빠져 있으므로, 통장 돈을 증권 예수금(1점)으로 옮기면 예수금이 점수에 새로 들어가 지표가 안정 쪽으로 움직일 수 있습니다. 이는 실제 매수·투자 수익이 아니므로 점수 개선이나 수익으로 표시하지 않습니다. |
| `hypotheticalPurchaseScore` | 12/02 확정 정책상 항상 null. 매수 가정의 수치나 실제 매수 완료를 표시하지 않습니다. |
| `lines[].effects` | 선택한 정확한 행의 검산 효과. `amountKrw` 또는 `score`, `certainty`, `comparisonEndDate`, `taxBasis`, `evidenceSummary`, `label`을 함께 사용합니다. 빈 배열/금액 null은 미확인 또는 해당 없음이며 0원으로 채우지 않습니다. |
| `validationStatus`, `selectable`, `issues` | 검증 결과, 선택 가능 여부, 제한 사유 |

**#134 금융 효과 연동 (구현 PR, 실제 DEV/FE 검증 전):** `FEE`는 모의 수수료(출금 구성), `WAIT_COST_ADVANTAGE`는 같은 원금의 오늘 대비 대기 비용 차이(세후 순효과 아님), `GENERAL_INTEREST`는 해당 회차의 조건부 만기 세전 기본이자(세율 미확인에도 검산되면 표시), `OTHER`는 과세율이 확인된 경우에만 제공하는 세후 기본이자 추정, `BONUS_INTEREST`는 계약 전체의 조건부 만기 우대 차액(세전, 중복 합산 금지)입니다. 효과의 기간과 과세 기준을 바꾸거나 서로 다른 효과를 합쳐 수익으로 표시하지 않습니다. `POST_DEPOSIT_SCORE`는 검산된 단일 직접 증권 입금 직후 지표이며 다른 계획 거래·매수 미반영, 정기이체 KEEP은 직접 입금 지표로 합산하지 않습니다. `postDepositScore` 및 API-20의 `originalPostDepositScore`/`editedPostDepositScore`는 내부 지표로만 사용하고 실제 화면에는 위치/방향을 표시합니다. 수정 미리보기 검산 실패 시 `edited` 효과와 점수는 미확인입니다. #141 만료 견적 가드와 함께 배포·검증합니다. 다음 달 처리되는 KEEP의 이자도 기준일 현재 확인된 해당 처리월 완료·예정액과 한도에 따라 조건부로 표시합니다. 회당 최소 인정액이 미확인(null)이거나 미달이면 우대 효과만 보류하고 KEEP·검산된 세전 기본이자는 유지합니다. `null`은 최소액 제한 없음 또는 우대 0원이 아닙니다. 실제 약정에 근거해 명시된 0은 다른 우대 조건 검산을 통과했을 때만 유효합니다. 12/07 명시된 시연 전용 우리자유적금 모의 약정(P01/P04)만 회당 30만원 이상 정상 자동이체를 인정한다고 가정합니다. 기존 10회 인정 실적, 11번째 정상 처리 및 만기 유지 등 조건부 우대 차액이며 실제 우리은행 최소액/확정 수익으로 안내하지 않습니다. 다른 미확인 조건의 우대 효과는 계속 보류합니다.

**배분액과 직접 실행액을 구분해 주세요.** P01은 이번 급여에서 적금 자동납입 300,000원 전액을 배정합니다. `amountKrw=300000`, `timing=KEEP`, `executionTotalKrw=null`(기관 자동 처리분). 추가 적금은 별도 NOW/WAIT 행입니다. 카테고리별 금액은 합산하되 직접 실행은 KEEP 제외. `existingFundingKrw`는 호환용 0 고정, 사용하지 않습니다. 이번 급여 선택 원금만 배분. 생활비(미납 카드 청구 포함)·약정 원리금·적금 자동납입·증권 정기이체를 각각 한 번 먼저 배정. 기존 계좌 잔액·미배분 급여·월급 외 유입금은 배분 계산 제외. 자동처리 예정분 KEEP, 추가분만 직접 실행. API-18/19는 세 VALID·첫 발표 3개 완료 후 가능. P01 Mock은 selectable=false. API-19는 runId 경로와 candidateId/revision/factPackVersion/planVersion 본문을 사용합니다.

**화면 테스트 자료:** [candidates.json](examples/candidates.json)

### STEP 8. 선택한 배분안 수정

**담당 이슈:** [#45](https://github.com/won-payday/frontend/issues/45)

**화면 흐름:** 선택 원안 확인 → 고객이 금액·일정을 수정 → 서버 재검산과 AI 비교 설명 → 원안과 수정안 나란히 표시.

**완료 전 확인:** 원안과 수정안 막대 2개, 장점은 초록·감수할 점은 주황, 검증 불가 사유, 유효 미리보기 번호와 실행 가능 여부를 확인합니다.


| 고객 행동 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 금액·일정 수정 후 재분석 요청 | API-20 · `POST /runs/{runId}/revisions` | 접수된 `runId` |
| 수정 결과 확인 | API-16 · `GET /runs/{runId}` | `impact`, `state` |
| 원안·수정 미리보기 다시 보기 | API-16 · `GET /runs/{runId}` | `impact.original`, `impact.edited`, `impact.previewId` |

API-20은 201 즉시 응답 대신 202 RUNNING/impact=null → API-16 폴링 방식입니다(DECISIONS.md 기준; FE 실연동 확인 필요). 임시 runId 경로에 planVersion, revision, factPackVersion, items[]를 보냅니다. 같은 runId에 새 revision의 미리보기를 생성하고 `impact.original`과 `impact.edited`, changes, benefits, tradeoffs를 비교합니다. executable=true이고 previewId가 있을 때만 수정안 적용 버튼을 활성화합니다. 최초 원안·비교는 임시 세션에서만 유지하며 적용 후에는 조회할 수 없습니다.

응답 유실 시 같은 runId·멱등 키·본문으로 API-20 재전송합니다. 기존 접수 반환 후 API-16을 조회하며 새 revision을 만들지 않습니다. 검증 성공 시 previewId가 반드시 있어야 합니다.

**화면 테스트 자료:** [editComparison.json](examples/editComparison.json)

### STEP 9. 최종 적용, 고객 승인 및 모의 실행

**담당 이슈:** [#45](https://github.com/won-payday/frontend/issues/45) · [#27](https://github.com/won-payday/frontend/issues/27)

**화면 흐름:** 최종 적용 → 고객 승인 → 항목별 실행 전 최신 조건 확인 → 고객 실행 확인 → 접수 및 결과 조회. 각각 다른 단계입니다.

**완료 전 확인:** 중복 실행, 견적 변경, 일부 성공, 실패, 결과 미확인, 통장 유지와 증권 입금의 의미를 확인합니다.


**최종 적용, 고객 승인, 실제 모의 실행은 서로 다른 단계**입니다. API-30이 성공해야 영구 계획이 생성되고, API-21 고객 승인 이후에만 실행을 요청합니다. 이체 완료는 실행 결과로만 판단합니다.

#### 최종 적용(API-30 제안) 및 임시 세션 취소(API-31 제안)

API-30 `POST /runs/{runId}/apply`에 salaryId, revision, factPackVersion, expectedPlanVersion, candidateId, source를 보냅니다. 원안은 CANDIDATE이며 previewId를 생략하고, 수정안은 PREVIEW와 최신 previewId를 보냅니다. [합성 요청/응답 예시](examples/contract-success.json)를 참고하세요.

적용 성공(200)은 실제 planId, version(최초 1), READY_FOR_CONFIRMATION을 반환합니다. 이후 /plans 호출에는 반환된 실제 Plan.planId를 사용하며, 임시 세션 화면 상태를 폐기하고, 이전 후보·대화·미리보기를 버립니다. 네트워크 응답 유실 시 원래 runId와 동일한 본문으로만 재전송합니다. 서버가 같은 적용 요청의 현재 결과를 반환합니다. 409이면 최신 상태를 확인하고, 404 RUN_NOT_AVAILABLE이면 만료/삭제된 세션을 다시 사용하지 않습니다. 고객이 적용 전 전체 배분 분석 취소를 명시적으로 요청한 경우에만 API-31 `DELETE /runs/{runId}`를 호출합니다. 기존 영구 계획에는 영향이 없습니다. 같은 급여에 이미 확정된 계획은 재분석·재적용할 수 없습니다. 동일 적용 요청 재전송은 기존 결과를 반환합니다.

**화면 이탈과 취소 구분:** 홈 이동·뒤로가기·수정 화면 닫기는 API-31 호출 대상이 아닙니다. 기존 `runId`의 유효 세션은 TTL/작업 정책에 따라 유지하고, 알고 있는 `runId`는 API-16으로 재조회합니다(GET은 TTL 연장 없음). 이미 접수된 적용·승인·실행은 브라우저의 요청 대기 중단으로 취소/롤백되지 않습니다. 재진입 시 API-24/27 및 알려진 `executionId`의 API-23으로 현재 서버 상태를 확인하고, PENDING/UNKNOWN이면 신규 실행을 금지합니다. 응답 유실 시 기존 멱등 요청 계약을 따릅니다.

#### 승인 및 항목별 모의 실행

| 고객 행동 | 호출할 API | 다음 처리 |
| --- | --- | --- |
| 최종 적용 계획 승인 | API-21 · `POST /plans/{planId}/approvals` | 실제 planId, planVersion, confirmed=true, confirmedQuotes[] → approvalId, items 확인 |
| 실행할 항목 선택 후 조건 확인 | API-29 · `POST /plans/{planId}/items/{itemId}/execution-check` | `status`, `checkRef`, 견적·잔액·사유 확인 |
| 조건이 맞는 경우 고객 실행 확인 | API-22 · `POST /plans/{planId}/items/{itemId}/executions` | 신규 202/PENDING의 `executionId` 저장 후 즉시 API-23 호출; 동일 키 200은 기존 상태 처리 |
| 모의 실행 결과 확인 | API-23 · `GET /executions/{executionId}` | `status`, `executedKrw`, `remainingKrw` |

승인 전에 API-27 상세의 approvalQuotes에서 미실행 견적 필요 항목의 최신 견적(원금·비용·총액·일자·유효시각)을 표시합니다. 고객이 확인한 lineId/quoteRef를 confirmedQuotes에 모두 담습니다(필요 항목이 없으면 [] 필수). 견적 변경 409 QUOTE_CHANGED는 API-27 재조회 후 고객이 다시 확인하고 새 멱등 키로 승인합니다.

실행 URL의 itemId는 API-21 승인 항목 items[].lineId 또는 대시보드의 pending[].lineId입니다. 임시 후보 lineId를 사용하지 않습니다. READY이고 요청액이 remainingKrw 및 currentlyExecutableKrw 각각 이하이며 유효한 checkRef/expiresAt, requiresReapproval=false일 때만 실행을 확인받습니다. 금액 초과·미확인 또는 실행 불가이면 BLOCKED, 조건 변경에 따른 재승인 필요 시 NEEDS_REVIEW입니다. 두 상태 모두 토큰과 expiresAt은 null이며 실행 버튼을 막습니다. 재승인이 필요한 경우 동일 영구 계획의 미실행 잔여액에 대해 API-21로 새 승인을 받은 뒤 API-29를 다시 호출합니다. 확인 토큰은 일회성이며 로그에 남기지 않습니다. KEEP은 기존 계좌에 돈을 남기는 항목으로 별도 이체하지 않습니다. 증권계좌에 입금하는 것은 주식·ETF를 매수하는 것과 다릅니다.

**API-22 신규 HTTP 202는 항상 접수 당시 PENDING 영수증입니다.** 모의 작업은 서버 요청 스레드 안에서 접수 커밋 후 별도 금융 트랜잭션으로 처리하지만 응답을 최종 상태로 바꾸지 않습니다. 202를 받으면 실행 ID를 저장하고 **즉시 API-23을 한 번 조회**합니다. 최종 상태이면 추가 폴링 없이 결과 화면으로 이동합니다. 조회에서도 PENDING/UNKNOWN인 경우에만 기존 ID를 적절한 간격으로 다시 조회하고, 화면 이탈 시 폴링을 중지하되 실행을 취소하지 않습니다. 재진입 시 알려진 ID로 다시 조회합니다. 동일 멱등 키/동일 본문의 HTTP 200도 현재 상태를 확인하여 아래와 같이 처리합니다.

| API-23 결과 `status` | 화면 처리 예시 |
| --- | --- |
| PENDING | '처리 중' 표시, 실행 버튼 비활성화, 기존 executionId 재조회 |
| SUCCEEDED | '실행 완료' 표시. executedKrw·remainingKrw 사용, API-24/25/26/27 갱신. 증권 후속 안내는 investmentFollowupAvailable=true일 때만. 잔여액이 0보다 크면 해당 항목은 아직 미완료이므로 최신 API-29 확인 후 잔여만 실행 가능 |
| PARTIALLY_SUCCEEDED | '일부 실행 완료' 및 실제 성공액/잔여액 표시. 나머지는 최신 확인 후 고객 확인 및 필요 시 재승인 |
| FAILED | '실행 실패' 및 reason 표시. 실패 확정 후 최신 API-29 및 고객 확인(필요 시 재승인) 후 새 키 사용 |
| DEFERRED | '실행 보류' 및 reason 표시. 변경 조건·견적을 API-27/29로 재확인, 필요 시 새 승인. 자동 재실행 금지 |
| UNKNOWN | '결과 확인 필요' 표시, 금액 null을 0원으로 바꾸지 않음. 기존 ID 재조회 및 새 실행 차단 |
| 조회 503/네트워크 오류 | '결과를 확인할 수 없어요' 및 재조회 안내. 기존 ID 보존, 성공/실패 단정 및 새 키 요청 금지 |

**형식 예시(합성 ID·금액, 실제 금융 검산값 아님)**

```text
POST API-22 → 202 { data: { executionId: "example-execution", status: "PENDING" } }
즉시 GET /api/v1/executions/example-execution → 200
  SUCCEEDED → 완료/잔여액 화면 및 홈·캘린더·이력·상세 재조회
  FAILED → 실패 사유 및 최신 조건 확인
  DEFERRED → 보류 사유 및 견적/승인 재확인
  PENDING / UNKNOWN → 기존 ID로만 재조회, 새 실행 금지
```

API-22의 409 `EXECUTION_IN_PROGRESS`에는 기존 목표 계약의 선택 필드 `error.executionId`가 #92에서 실제 반환됩니다. 일반 오류의 공통 필드(code, message)는 유지하고 해당 오류에만 본인 기존 실행 ID를 추가합니다.

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "EXECUTION_IN_PROGRESS",
    "message": "동일 항목의 기존 실행이 처리 중입니다.",
    "executionId": "example-execution"
  }
}
```

이 경우 신규 POST를 중단하고 `GET /api/v1/executions/example-execution`으로 바로 결과를 확인합니다. API-29의 `existingExecutionId`와 API-22의 `error.executionId`를 혼동하지 않습니다.

#### 실행 버튼을 눌렀는데 응답이 없으면?

네트워크가 끊겼다고 금융 실행에 실패한 것은 아닙니다. 실행 버튼을 다시 누르게 하기 전에 기존 요청의 결과를 확인합니다.

1. 실행 ID(`executionId`)를 받았다면 API-23으로 조회합니다.
2. 실행 ID를 받지 못했다면 처음 보낸 **동일한 멱등 키(Idempotency-Key)와 동일한 요청 본문**으로 API-22를 다시 호출합니다. 이미 접수된 건이면 HTTP 200으로 기존 실행 ID와 상태를 받습니다. 200 자체를 금융 성공으로 표시하지 않습니다.
3. 처리 중(PENDING) 또는 결과 확인 필요(UNKNOWN)라면 다른 키를 만들어 재실행하지 않습니다. 서버가 중단된 요청을 별도로 확인하고 정리합니다. API-23 조회는 금융 작업을 실행하지 않습니다.
4. 다른 키로 같은 항목을 요청해 `EXECUTION_IN_PROGRESS` 오류(409)가 발생하면 응답의 `error.executionId`에 있는 본인 기존 실행 ID를 조회합니다. API-29가 BLOCKED로 응답하면 새 실행 토큰을 요청하지 않습니다. 기존 실행이 있으면 existingExecutionId를 사용하고, ID 미확인 시 API-27 executions에서 lineId가 해당 영구 itemId인 PENDING/UNKNOWN 실행의 executionId를 찾은 뒤 API-23을 호출합니다.
5. 실패·보류 또는 일부 성공이 확정되면 최신 잔여액, 조건·견적을 API-29로 확인하고 고객 확인 및 필요한 재승인 후 새 키로 요청합니다. 이미 성공한 금액은 다시 실행하지 않습니다.

`IDEMPOTENCY_CONFLICT`(409)는 같은 키를 다른 요청에 사용했다는 의미입니다. 원래 요청과 결과를 먼저 확인합니다. 조회 장애(503)에서는 결과를 확정하지 않고 연결 회복 후 기존 요청을 확인합니다.

**화면 테스트 자료:** [executionCheck.json](examples/executionCheck.json)은 실행 불가 예시이고, [executionPending.json](examples/executionPending.json)은 처리 중 상태의 합성 계약 예시입니다. 앞 파일에서 막힌 실행이 뒤 파일로 이어진 실제 거래 기록이 아닙니다.

### STEP 10. 대시보드·캘린더·배분 이력

> **#130 배포·촬영 주의:** `currentSalaryId`는 기존과 의미가 달라지는 동작 계약 변경입니다. 현재 12/06~10 표준 초기 archive는 실제 거래 시각이 당일 06:00 KST 원천 기준 이하이므로, 이후 최초 설정을 완료한 고객에게 신규 자동 배너가 뜨지 않습니다. 기존 급여 수동 배분은 `availableSalaryId` → API-13/14를 연결한 프론트에서만 진입할 수 있습니다. 프론트 담당자의 연동 및 촬영·배포 순서 합의 전 이 변경을 단독 머지·배포하지 않습니다. 실제 신규 입금→자동 배너 촬영은 [#132](https://github.com/won-payday/backend/issues/132)의 검증된 신규 원천 입금 경로 및 조회 갱신이 필요합니다. 그 전에는 기존 월급 수동 배분을 촬영 대안으로 검토하며 과거 거래 시각/완료 기록 변경이나 가짜 신규 이벤트로 자동 배너를 우회하지 않습니다.

**API-24 배포·롤백 호환성 (#130):** 기존 계약은 `availableSalaryId` 필드 자체가 없으며 `currentSalaryId`에 과거 미적용 급여도 반환합니다. 새 계약은 두 필드가 항상 존재하며 각각 nullable입니다. 따라서 필드 누락과 명시적 null은 다릅니다.

| FE 계약 | BE 계약 | 판단 |
| --- | --- | --- |
| 기존 | 기존 | 이전 동작 유지 (과거 급여도 배너에 표시될 수 있음) |
| 기존 | 신규 | 수동 진입 누락 가능 — 배포 금지 |
| 신규 | 기존 | 수동 참조 필드 누락 및 과거 급여를 신규 배너로 오인 가능 — 단독 BE 롤백 금지 |
| 신규 | 신규 | 대기/수동 배분/신규 자동 배너 계약 일치 |

배포 전 BE·FE 담당자와 인프라 담당자가 검증된 이전/신규 FE·BE 이미지 digest 쌍을 기록합니다. 장애 시 양쪽 요청 유입 및 자동 배포를 조율하고, 호환성이 검증된 FE·BE 버전 쌍으로 함께 복구한 뒤 API-24 응답(필드 존재/값), 대기 화면, 수동 배분 진입, 신규 배너를 해당 버전의 계약대로 재검증한 후 서비스를 재개합니다. 이전 쌍은 이전 동작으로 복구되는 것이지 신규/수동 분리 정책을 지원하는 것이 아닙니다. 복구 후 브라우저 캐시/기존 세션의 버전 혼용도 확인합니다. 새 FE의 구 BE 호환 경로가 별도로 구현·검증·승인되기 전 BE만 롤백하지 않습니다. 구 응답의 `currentSalaryId`를 신규 입금 증거로 가정하지 않습니다. 기존 금융/배분 이력은 보존하며 앱 버전 복구를 위해 DB를 임의 초기화하지 않습니다. #132의 입금 전 전용 자료·운영자 입금 경로가 적용된 경우 그 상태에 대한 복구 호환성도 별도로 검증합니다.


**#23 2차 연결 범위:** API-11 설정 완료 후 API-24/25를 요청합니다. currentSalaryId는 최초 완료 후 실제 입금이 확인된 최신 급여 자동 배너용입니다. null이면 대기 화면; availableSalaryId가 있으면 별도 '기존 월급 배분하기' 버튼에서 API-13/14로 진입합니다. API-13 ELIGIBLE 및 양수 한도 확인 후 시작합니다. 계획이 없으면 생활비 금액 null, pending=[]입니다. 적용된 계획은 hasPlan=true 및 현재 업무 버전의 직접 미실행 항목을 조회할 수 있습니다. KEEP·기관 자동처리 항목은 수동 실행 카드가 아니며 성공액만 차감합니다. 생활비 세 금액은 적용 당시 금융 원천과 사용액 귀속이 검증되기 전 null(미확인)이며 0으로 채우지 않습니다. API-26의 planId로 API-27 상세·견적·기존 실행 증빙을 조회합니다. 견적이 필요한 항목의 approvalQuotes가 UNKNOWN이거나 총액/유효 조건 미확인이면 승인하지 않습니다. API-25는 직접 예정 항목을 ESTIMATED, 검증된 출금과 연결된 성공만 POSTED로 제공합니다. 성공 출금 대조는 조회 월과 해당 월의 연계 기관 일정에 한정하며, 취소 계획의 예정/실행 투영은 제외하되 실제 원천 거래는 보존합니다. 당월 예정 잔여액은 과거 성공액도 차감합니다. 해당 월 원천 연결 불일치·기관 지급 부분 잔여 미확인은 503 PAYDAY_TEMPORARILY_UNAVAILABLE입니다. #92의 실행 성공 후 금융 원천 기준시각 및 조회 증빙 갱신이 검증되기 전에는 성공 영수증만으로 실제 출금을 표시하지 않습니다. 503은 준비 중/일시 장애 안내와 재조회로 처리하고 적용·실행을 재요청하지 않습니다. #91/#57/#92 실제 저장·승인·실행 및 생활비 집계·기관 부분 지급 회귀는 시연 전 필수입니다. 상세: [#23 구현 범위](DASHBOARD_IMPLEMENTATION.md).

**담당 이슈:** [#9](https://github.com/won-payday/frontend/issues/9) · [#35](https://github.com/won-payday/frontend/issues/35)

**화면 흐름:** 첫 대시보드와 배분 후 대시보드 → 생활비·미실행 항목·금융 캘린더·월급 배분 기록. 시연 초기화는 별도 승인된 기능입니다.

**완료 전 확인:** 계획 없음/있음, 예정·실제·부분 성공, 남은 생활비, 선택한 최종 계획만 표시되는지 확인합니다.


| 화면 | 호출할 API | 화면에 사용할 값 |
| --- | --- | --- |
| 대시보드 | API-24 · `GET /dashboard` | `hasPlan`, `remainingLivingKrw`, `spentKrw`, `pending`, `currentSalaryId`, `availableSalaryId` |
| 월별 캘린더 | API-25 · `GET /calendar?month=2026-12` | `days`, `entries` |
| 이전 월급 배분 이력 | API-26 · `GET /plans` | `items`, `nextCursor` |
| 이력 상세 | API-27 · `GET /plans/{planId}` | `plan`, `latest`, `selectedRole`, `executions`, `approvalQuotes` |

계획이 없을 때는 [dashboardEmpty.json](examples/dashboardEmpty.json)을 참고합니다. 캘린더는 [calendar.json](examples/calendar.json)의 날짜별 항목과 예정·실제 상태를 사용합니다. 생활비 막대는 예정 지출 → 남은 생활비 → 사용액 순서로 보여줍니다. 추가 여유금은 생활비와 구분하고 최종 적용 계획의 배분 기록에서 별도 항목으로 표시합니다. **현재 API-24 대시보드 응답은 추가 여유금을 별도 제공하지 않습니다(구현-24).** 실제 이력 상세(API-27)에서 서버가 제공한 최종 계획의 추가 여유금 항목을 사용합니다. 대시보드 별도 표시가 필요하면 API 계약·원천을 백엔드 담당자와 확인하며 누락된 값을 임의 생성하거나 생활비에 더하지 않습니다. 캘린더의 지출일은 빨강, 수입일은 파랑, 겹치면 파랑, 금액 단위는 만 원입니다. 미적용 후보의 금액이나 아직 성공하지 않은 거래를 실제 사용 금액에 합치지 않습니다. 이력은 급여별 최신 적용 계획과 승인·실행 증빙만 조회합니다. 분석 대화·임시 원안/수정 비교는 적용 이후 조회할 수 없습니다.

**시연 초기화:** [#35](https://github.com/won-payday/frontend/issues/35)는 시연 전용 기능입니다. 취소 시 상태 유지, 성공 시 이전 분석·계획·실행·캐시 정리와 API-01로 진입 상태 재확인을 검증합니다. 실제 초기화 API와 권한은 [backend #67](https://github.com/won-payday/backend/issues/67) 계약 확인 전 Mock으로만 구현하고 운영 고객에게 노출하지 않습니다.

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

#### POST 요청은 어떻게 보내나요?

현재 `src/api/client.ts`에는 공통 Axios 객체와 GET용 `getApiData`가 있습니다. 아래는 API-14 호출을 이해하기 위한 **예시 코드**이며 아직 공통 POST 함수가 구현된 것으로 가정하지 않습니다. 실제 인증·요청·멱등 키 관리는 [#7](https://github.com/won-payday/frontend/issues/7) 담당자와 공통 구현으로 맞춰 주세요.

```ts
import { apiClient } from './client';
import type { ApiResponse } from './client';

// 사용자가 확정한 실제 입력값과 로그인 응답을 받았다고 가정합니다.
// idempotencyKey는 같은 작업을 재시도할 때 동일하게 유지합니다.
async function createRun<T>(
  salaryId: string,
  principalKrw: number,
  accessToken: string,
  idempotencyKey: string
): Promise<T> {
  const { data } = await apiClient.post<ApiResponse<T>>(
    '/runs',
    { salaryId, principalKrw },
    {
      headers: {
        // 공통 apiClient의 브라우저 인증/의도 헤더 사용
        'Idempotency-Key': idempotencyKey,
      },
    },
  );
  if (!data.success || data.data === null) {
    throw new Error(data.error?.message || '분석을 시작할 수 없어요.');
  }
  return data.data;
}
```

`T`는 실제 OpenAPI Session 응답 타입을 사용합니다. API-14 경로·계약은 검토안이므로 실제 DEV 연동 전에 확인합니다. 실제 토큰·계좌·비밀번호를 하드코딩하거나 로그에 출력하지 않습니다. HTTP 오류는 Axios가 예외로 전달할 수 있으므로 호출 측에서 상태 코드와 오류 본문을 확인합니다(아래 참조). 위 예시를 공통 계약 확정 없이 복제하지 않습니다.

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

#### 브라우저에서 실제 요청 확인하기

1. 개발 환경을 실행하고 Chrome 개발자 도구(F12 또는 우클릭 → 검사)의 Network(네트워크) 탭을 엽니다.
2. Fetch/XHR 필터를 선택하고 확인할 버튼을 클릭합니다.
3. 요청의 URL·메서드·상태 코드, Payload(보낸 값), Response(서버 응답)를 확인합니다.
4. OpenAPI와 일치하는지 확인하고 성공·실패 화면이 올바른지 검증합니다. 202는 접수이지 업무 완료가 아닙니다.
5. 문제가 있으면 담당 이슈 번호, API 번호, 환경(Local/DEV), Mock 여부, 기대/실제 결과를 백엔드 담당자에게 전달합니다. 토큰·비밀번호·개인 금융정보는 캡처와 로그에서 가립니다.

| 확인 결과 | 다음 행동 |
| --- | --- |
| 요청 자체가 안 보임 | 버튼 이벤트와 데이터 연결 확인 |
| 401 | 로그인 토큰·인증 상태 확인 |
| 404 | URL과 서버 구현·배포 상태 확인. RUN_NOT_AVAILABLE이면 세션 만료 처리 |
| 409 | 응답 error.code 확인 후 최신 데이터 다시 조회 |
| 503 / 네트워크 오류 | 서버 접속 및 활성화 여부 확인. 실행 결과 미확인 시 새 실행 금지 |

### 5-3. 화면 이동에 필요한 ID

ID는 데이터를 찾기 위한 번호입니다. 앞 API에서 받은 ID를 다음 API에 넘겨야 합니다. 테스트 JSON의 예시 ID를 실제 요청에 그대로 쓰지 않습니다.

```mermaid
flowchart LR
    S["salaryId<br/>월급 번호"] --> R["runId<br/>임시 분석 번호"]
    R --> C["candidateId<br/>선택한 후보 번호"]
    C --> P["planId<br/>최종 적용된 계획 번호"]
    P --> A["approvalId<br/>고객 승인 번호"]
    A --> E["executionId<br/>모의 실행 번호"]
```

| ID·버전 | 어디서 받나요? | 어디에 사용하나요? |
| --- | --- | --- |
| `salaryId` | 급여 확인 및 대시보드 응답 | 배분 계획 생성 |
| `runId` (임시 세션) | API-14 Session | /runs 하위 시작·조회·선택·수정·적용·취소 |
| `planId`, `version` (영구 계획) | API-30 최종 적용/27 상세 | /plans 하위 고객 승인·실행·이력; ID는 불투명 문자열 |
| `runId`, `revision`, `factPackVersion` | 분석 시작·진행 응답 | 질문 답변, 최종 후보 선택 |
| `questionId` | 현재 질문 | 해당 질문의 답변 |
| `candidateId` | 최종 후보 목록 | 고객 선택·최종 적용 |
| `previewId` | 검증된 impact | 수정안 최종 적용 |
| 영구 `lineId` | API-21 승인 items[] | API-29/22의 itemId |
| `approvalId` | 고객 승인 응답 | 실행 전 확인·실행 |
| `checkRef` | 실행 전 확인 응답 | 확인된 조건으로 실행 |
| `executionId` | 실행 요청 응답 | 실행 결과 조회 |

Session.planVersion/Run.planVersion은 기존 적용 업무 버전(최초 0), Plan.version은 실제 영구 업무 버전(최초 1 이상)입니다. 후속 요청의 planVersion, 적용 요청의 expectedPlanVersion에 사용합니다. revision(요청/미리보기 세대), factPackVersion(공통 자료 data_version) 및 DB lock_version과 서로 다른 값입니다. 예시 파일 속 ID와 버전을 실제 요청에 그대로 고정하지 않고 서버의 최신 응답을 사용합니다.

---

## 6. 공통 처리 규칙 및 예외 상황

| 상황 | 프론트에서 지킬 것 |
| --- | --- |
| 금융 숫자 | 원화 금액은 원 단위 숫자로 받습니다. 화면에 3,200,000원처럼 포맷합니다. |
| 미확인 값 | null은 미확인, 0은 실제 0입니다. null을 0으로 바꾸지 않습니다. 날짜는 KST 기준이며 서버가 제공한 날짜를 사용합니다. |
| 인증 | 동일 출처 브라우저는 공통 apiClient 의도 헤더와 HttpOnly 쿠키 사용. 비브라우저는 기존 Bearer. 토큰/비밀값 저장 금지. 실제 HTTPS/DEV 검증 별도. |
| 중복 클릭 | Idempotency-Key가 필수인 API는 같은 작업·같은 본문의 재시도에 같은 키를 사용합니다. 버튼을 처리 중 비활성화하고 변경된 요청에 이전 키를 재사용하지 않습니다. |
| 202 응답 | 접수 완료일 뿐입니다. 분석·수정·실행 결과를 각각 조회합니다. |
| 401 / 403 | 로그인 재확인 또는 권한 안내 |
| 409 | 오래된 분석·계획 버전, 견적 변경, 중복 등. 최신 상태 다시 조회 |
| 400 / 422 | 입력값 또는 업무 조건 안내 |
| 404 RUN_NOT_AVAILABLE | 만료/삭제/유효 세션 없음. 임시 화면을 폐기하고 재분석 안내 |
| 기타 404 / 500 / 503 | 대상 없음 또는 일시 장애 안내. 알 수 없는 오류 코드도 일반 안내 표시 |
| 실행 결과 미확인 | 기존 executionId로 결과를 확인합니다. ID를 못 받았으면 원래 키·본문을 재사용합니다. PENDING/UNKNOWN에서는 새로운 키로 실행하지 않습니다. |

Idempotency-Key는 API-02, 03, 09, 11, 14, 15, 17, 20, 21, 22, 32의 요청 헤더에 필요합니다. API-30은 같은 세션 UUID와 동일 적용 요청 지문으로 응답 유실을 처리합니다. 동일 작업의 키 관리, 분석 재시도 제한과 세 후보 검증 실패 처리는 [공통 API 규칙](API_RULES.md) 및 [팀 논의 사항](DECISIONS.md)을 참고합니다. 실제 인증·요청 함수·타임아웃 및 재승인 방식은 구현과 함께 검토하며 임의로 확정하지 않습니다.

## 7. 개발 완료 전 체크리스트

- [ ] 최신 기획의 화면 흐름대로 연결되고 뒤로 가기/다시 조회가 동작합니다.
- [ ] 시연 기대값은 독립 검산 시나리오와 Seed를 기준으로 확인하며, 화면용 합성 성공 Mock과 P01 미검증 데이터를 섞거나 가상 기획 예시 금액을 하드코딩하지 않았습니다.
- [ ] 금액 표시, 미확인(null), 로딩, 실패, 빈 목록을 구분합니다.
- [ ] 분석 중 조회, 질문 답변, 회의 발언의 중복 방지, 세션 만료·최신 버전 전환을 테스트했습니다.
- [ ] 미검증 후보와 실행 불가 계획의 선택·승인·실행 버튼이 비활성화됩니다.
- [ ] API-30 적용 전후의 runId/planId 분리와 API-30 적용, 동일 적용 요청 재전송, API-31 취소·TTL 만료를 확인합니다.
- [ ] 적용·승인·실행 결과를 구분하고 중복 실행을 방지합니다. 응답 유실, 동일 키 PENDING, 실패·보류, UNKNOWN, 409 중복 처리도 확인합니다.
- [ ] 실제 서버를 연동할 때 Mock 모드를 끄고 인증, 요청·응답 및 오류를 검증합니다.
- [ ] frontend 저장소에서 `npm run lint`, `npm test`, `npm run build`를 실행하고 PR에 결과와 화면 캡처를 남깁니다.

### PR에 무엇을 기록하나요?

| 항목 | 작성 예시 (실제 확인 결과로 변경) |
| --- | --- |
| 담당 이슈 | frontend #43 |
| 구현 내용 | 자산 화면과 최초 설정 화면 연결 |
| 환경 | Local / 공용 DEV |
| 데이터 | Mock / 실제 API (각 API별 구분) |
| 테스트 | lint, test, build의 실행 결과 |
| 정상 및 오류 화면 | 실제 화면 캡처와 발생 조건 |
| 연동 대기 | 아직 호출할 수 없는 API 및 사유 |

아직 결정되지 않은 UI 정책이나 API 계약의 차이는 [팀 논의 사항](DECISIONS.md)에서 확인하고 백엔드 담당자와 협의합니다.

---

## 8. AI를 활용한 개발 방법

Claude Code, Codex 등 기존 저장소를 읽고 수정할 수 있는 개발 도구에 아래 요청문을 전달할 수 있습니다. 도구가 저장소에 접근할 수 없다면 파일·명세를 직접 제공하고 명령어 또는 수정안을 받으세요.

<details>
<summary>복사용 요청문 ① 담당 이슈 이해 및 구현</summary>

```text
나는 비전공자이며 우리WON 페이데이 프론트엔드를 개발하고 있어.
담당 이슈: [내 이슈 URL]

최신 12/2 기획안, FRONTEND_GUIDE.md, openapi.yaml,
프론트 저장소의 기존 코드와 관련 PR을 확인해 줘.
기획안이 기능·서비스 동작의 최우선 기준이야.

1. 이 이슈에서 만들 화면, 작업 순서, 선행/병행 작업을 쉽게 설명해 줘.
2. 현재 작업 브랜치와 변경 상태를 확인하고 기존 작업을 보존해 줘.
   이미 관련 브랜치나 PR이 있으면 재사용해 줘.
3. 공통 UI와 API 연결 코드를 재사용하여 내 담당 기능을 구현해 줘.
4. 백엔드 미구현 부분은 명세에 맞는 Mock을 사용해 줘.
   실제 응답과 Mock을 분리하고, 미확인 값을 임의로 만들지 마.
5. 금융 계산·AI 호출을 프론트에서 구현하지 마.
   미확정 API를 임의로 만들지 말고 협의할 내용으로 기록해 줘.
6. 로컬 테스트 후 변경 파일, 구현 내용, 미구현 범위,
   Mock/실제 API 연결 여부와 검증 결과를 설명해 줘.
```

</details>

<details>
<summary>복사용 요청문 ② 테스트 및 PR 생성</summary>

```text
현재 변경 내용이 내 담당 이슈와 최신 기획안에 맞는지 검토해 줘.
다른 팀원의 변경을 삭제하지 말고 lint/test/build와 관련 화면 테스트를 실행해 줘.
성공·실패 여부와 남은 작업을 설명하고,
문제가 없으면 작업 브랜치에 커밋·푸시한 뒤 develop 대상 PR을 생성해 줘.
기존 PR이 있으면 해당 브랜치를 갱신해 줘.
기존 PR 템플릿을 지키고 관련 이슈, 변경 내용, 실제 테스트 결과,
Mock/실제 연동 여부를 비전공자도 읽기 쉽게 작성해 줘.
미완료라면 Draft PR을 사용해 줘. 직접 merge하거나 리뷰를 대신 게시하지 마.
```

</details>

AI 결과를 그대로 신뢰하지 말고 실제 브라우저에서 화면을 확인합니다. 테스트하지 않은 결과를 성공이라고 기록하지 않으며, 외부 AI에 실제 토큰·비밀번호·개인 금융정보를 전달하지 않습니다.

<details>
<summary>참고: 기존 API v0.1.0 경로를 사용하고 있었다면 펼쳐 주세요</summary>

### 이전 GitHub v0.1.0과 경로 매핑
| 이전 GitHub 경로 | 개정 경로 |
|---|---|
| /members/me | /entry (사용자 표시 정보는 /auth/login 결과) |
| /mydata/status, /mydata/sync | /consents, /syncs, /syncs/{syncId} |
| /accounts, /payday/settings | /assets, /settings/payroll (목표 설정 제외) |
| POST /expenses, PUT /expenses/{expenseId} | PATCH /expenses |
| /payday/deposits, /payday/deposits/{transactionId}/classification | /internal/payroll-events, /salaries/{salaryId}, /transactions/{transactionId}/classification |
| POST /allocations | POST /runs + POST /runs/{runId}/start |
| GET /allocations/{allocationId} | GET /runs/{runId}, GET /runs/{runId}/candidates, GET /plans/{planId} |
| /allocations/{allocationId}/answers, /retry | /runs/{runId}/questions/{questionId}/answers, POST /runs/{runId}/start (같은 세션 재시도) |
| PATCH /allocations/{allocationId}, /confirm | POST /runs/{runId}/revisions → POST /runs/{runId}/apply → POST /plans/{planId}/approvals (영구 ID) |
| GET /allocations | GET /plans |
| /allocation-items/{itemId}/execution-check, /execute, /executions | /plans/{planId}/items/{itemId}/execution-check, /plans/{planId}/items/{itemId}/executions, GET /executions/{executionId} |
| /dashboard, /calendar | 유지 (응답·월 조회 형식 보완) |

기존 v0.1.0 경로와 새 경로를 동시에 구현하지 않는다. 별도 호환 경로 필요 시 팀 결정.

</details>

## #54 급여 API 연동

- API-13에서 입금액과 `selectableMaxKrw`를 별도로 표시한다. 한도 `null`과 0원은 각각 미확인·선택 불가로 안내한다. `ALREADY_PLANNED`이면 `existingPlanId`를 사용한다. 상세 응답은 [급여 연동 기준](PAYROLL_IMPLEMENTATION.md)을 참고한다.
- API-12는 기관 서버 전용이다. API-14에서 같은 원금 검증을 재사용할 수 있으며, 분석 세션 구현은 #21 범위다.

API-15 시작 요청에는 API-14 응답의 `planVersion`과 `revision`을 함께 보냅니다. `STALE_VERSION`이면 고객이 확인한 금액과 최신 세션을 다시 대조합니다.
기존 고객 수정안은 `schedules`의 고객 일정 ID를 비활성화 요청에 사용합니다. 연결된 기관 원천은 `institutionSchedules`에 자체 ID로 표시합니다. 고객 수정안의 원천 금액은 비교 표시용입니다.

## 12/03 추가 연동 확인

- 대시보드 currentSalaryId가 null이 아니면 최초 완료 이후 실제 입금이 확인된 급여 자동 배너 표시. availableSalaryId는 최신 미적용 급여의 수동 선택용. 알림 동의와 독립, 해당 급여 적용 후 숨김. 기존 계획 조회는 계속 가능.
- 필수금 부족은 Run BLOCKED + issues[].shortfallKrw(원). 조회 실패는 0원으로 처리하지 않음.
- 만기금은 정보 제공용입니다. API-05의 `accounts[].maturity`는 활성 예적금 계약 만기일(`date`), 확인된 0원 초과 지급 예정액(`amount`), 지급 예정일(`payoutDate`)을 함께 제공합니다. 0원 이하인 지급 원천은 두 값 모두 null입니다. `maturity` 자체가 null/생략될 수 있고, 금액·지급일이 null이면 ‘확인 중’으로 표시합니다(0원/계약 만기일로 대체 금지). API-25는 #23 원천 캘린더 1차 구현으로 확인된 자동해지 지급일과 양수 금액이 있을 때만 지급 예정일 기준 예정 수입을 표시합니다. 실제 입금은 일반 거래로 표시하며 중복 제외합니다. 만기금은 생활비·선택 예산·배분 합계에 포함하지 않으며 전용 화면/실행은 없습니다.
- [의견 요청 Mock](examples/opinion.json), [부족액 Mock](examples/insufficientPrincipal.json). API-32는 #90 작업 브랜치 구현 및 CI/DEV 확인 전 Mock으로 사용.
- 최종 확인 팝업 및 신규 재승인 UX는 이번 변경 범위 제외. 기존 승인·실행 확인 유지.

## 12/04 프론트 연동 우선 계약

[12/04 확정 계약 및 현재 연동 기준](DECISIONS.md#1204-확정-계약)을 단일 정책 원문으로 사용한다. #93은 API-07의 PREVIOUS_BUSINESS_DAY 고정·생략 허용 변경 이력이다. 실제 지원 여부는 최신 코드와 대상 환경 응답으로 확인한다.
- API-08/09: counterpartyName 전송 금지, institutionSchedules 읽기 전용, schedules 생활비만 편집. itemName을 제목으로 표시.
- API-25: 서버가 보정한 예정 급여와 실제 거래를 구별. 만기금 payoutDate 기준, 계약 만기일 대체 금지. 날짜·금액 null은 미확인.
- 기존 P01 CALENDAR_DAY 예시·검산(12/25)은 과거 검산용. 새 정책의 12/25 예정 급여는 12/24; #93 새 경계 테스트 추가, 실제 입금 및 독립 금융 검산·DEV 검증 별도.


**홈 미실행 목록:** 지난 급여의 FAILED/DEFERRED 등 실제 미완료 항목도 취소되지 않은 계획이라면 계속 노출합니다. 기간 경과만으로 완료 또는 취소 처리하지 않습니다. 생활비 세 값이 null이면 0원 막대를 그리지 말고 확인 중으로 표시합니다. 계획 상세의 생활비 배분액은 사용액 또는 잔여액의 대체값이 아닙니다.

### 역할별 투자액 및 상환일 질문 (#107)

- 두지(DOOJI): 필수 자동납입 및 기존 증권 정기이체는 유지하고 **추가** 증권계좌 입금의 검산된 금액만 선택한다. 0원도 유효한 선택이다. 입금은 매수 실행이 아니다.
- 위비(WIBEE): 동일 대출·동일 추가 상환원금에 대한 오늘 및 이후 날짜의 검산된 모의 견적, 같은 비교 종료일의 비용 근거가 모두 있는 경우만 질문한다. 서버가 부여한 `label`에 날짜/총출금/원금을 표시하며 `amountKrw=null`이다. 날짜 문자열·상대일·출금액을 다시 계산하거나 `amountKrw`로 제출하지 않는다. 실행 전 최신 견적 확인은 별도(#23/#57); #104 만료 견적 분석 재개 정책 미해결 유지.
- 두 질문은 `scope=LOCAL_PREFERENCE`, `allowDirectAmount=false`, `requiresGlobalConfirmation=false`. API-17은 최신 API-16의 `revision`, `factPackVersion`, `questionId` 및 선택한 `optionId`로 OPTION을 보낸다(`globalApplicationConfirmed=false`, `amountKrw` 생략). SKIP은 optionId와 amountKrw 모두 생략. 날짜 0/금액 0과 SKIP은 다르다.
- 202 및 Link 이후 기존 API-16 상태 조회. 개인 답변은 해당 역할에만 반영하고 자료 버전·다른 검증 후보·공통 답변은 유지한다. 해당 역할 계산 체크포인트만 무효화하며 다른 역할은 기존 저장 결과를 복원한다. 결합 검산 미지원으로 한 역할당 개인 질문 최대 하나(건너뛰기 포함). 공통 조건 변경은 기존대로 모든 개인 답변/후보/계산 무효화.
- 기존 API 구조·팀 원문·출력 스키마·정상 Seed·독립 기대값 변경 없음. 실제 모델 활성화/DEV/FE 검증, 독립 기대값은 #58/#68 별도. 팀 합의된 #109의 시연 Seed 및 공통 소비계획 우선 발급은 #110에서 반영하며 #107에서는 선행 구현을 변경하지 않는다.

### 두지 조건부 소비 절감 질문 (#108)

- `askedBy=DOOJI`, `scope=LOCAL_PREFERENCE`, `allowDirectAmount=false`, `requiresGlobalConfirmation=false`. 서버 `text`, `choices[].label`, `optionId`로 표시한다. 선택 금액은 이번 급여 주기 전체 변동생활비(이미 사용한 금액 포함)이며 남은 생활비 또는 차감액이 아니다.
- 절감/유지 OPTION은 최신 revision/factPackVersion 및 optionId만 보내고 globalApplicationConfirmed=false. SKIP은 optionId/amountKrw 생략. 202 후 API-16 재조회. 기존 공통 자료·다른 역할 후보를 초기화하지 않는다. 오류/재시도는 기존 API-16/17 규칙 유지.
- 절감 후보는 실제 지출이 확정된 것이 아니므로 서버 후보 `premises` 및 생활비 행 `certainty=CONDITIONAL` 표시. 유지/SKIP은 공통 전망. 정상 Seed에서 절감 질문을 강제로 표시하지 않는다. #110 공통 조건 확정 이후 결합 제약 검증 및 #58/#68 실제 모델/FE/DEV 검증 별도.

### #109/#110 공통 소비계획 우선 질문 (12/06 팀 합의)

- 시연 P01의 최근 완료 급여 주기 계좌 변동생활비를 10/20/30만원으로 변경한다(기존 20/20/20). 합계 60만원·평균 20만원·현재 잔액 345만원·선택 원금 320만원 유지. 거래 19행(금액 2행, 잔액 18행)만 변경하며 다른 고객·현재 거래·카드/대출/자동납입·기존 독립 기대값은 유지한다.
- 새로운 공통 분석에서는 실제 두 전망의 생활비/필수액 차이, 예산 충족, 근거 및 미응답을 검증한 경우에만 서버가 모델 호출 전에 질문을 발급한다. 저장된 CALC의 지문/종료/재개와 이미 확정된 공통 결과는 유지한다. P01 전용 분기나 무조건 질문 없음. 기존 모델 활성화 금지 및 분석 서비스의 비활성 차단은 유지하므로 실제 사용자 화면에서 확인하려면 별도 승인 및 통합 검증이 필요하다.
- 평균 20만원 → 생활비 125만원/필수 205만원/선택 115만원, 최대 30만원 → 135/215/105만원. 두 OPTION은 전체 적용 확인 후 revision 증가, SKIP은 기본 전망과 revision 유지. 해당 수치는 별도 검산 후보이며 #58 독립 기대값 승인 전 TODO를 유지한다.
- 두지 절감: 정상 P01 최저 관측액 10만원은 예정 변동지출 20만원 하한보다 작아 SKIP 후에도 질문하지 않는다. 평균/최대 확정 시에도 개인 절감 결합 금지. 기존 격리 20/30/40만원 예제로 절감/유지/SKIP과 다른 후보·공통 CALC 보존 회귀를 별도로 유지한다. 위비는 만기일·최소 부분상환금 미확인으로 모든 공통 답변 경로에서 추가 상환 후보 차단. #104 견적 만료 정책 및 #58/#68 검증은 별도.
- 기존 실제 고객 거래 수정이나 공유 DB 적용은 하지 않는다. #70 승인·백업/복원·전 WAS drain·이전 조회/세션 호환성 확인 및 별도 실제 환경 검증 후 적용한다.

**FE 연동 변경:** API-15 시작 → API-16 `NEEDS_INPUT`이 공통 AI 응답보다 먼저 나타날 수 있다. `askedBy=COMMON`, `scope=GLOBAL_CONSTRAINT`, `factPackVersion=null`, `allowDirectAmount=false`, `requiresGlobalConfirmation=true`. 기존 API-17의 OPTION은 최신 revision·factPackVersion(null)·optionId·globalApplicationConfirmed=true로 전송; SKIP은 optionId/amountKrw 없이 globalApplicationConfirmed=false. 202 이후 API-16 재조회하고 OPTION 이후 새 revision과 서버 금액을 사용한다. 질문이 없는 경우 기존 분석 진행 UI 유지. P01 시연 금액과 질문을 UI에 하드코딩하지 않는다. 기존 REST 경로/필드/enum 변경 없음.

### #21 첫 발표 완료 기준 (12/06)

- 동일 runId/revision의 세 VALID 후보 및 고유 ID를 검증하고 푸딩→위비→두지 OPENING만 호출한다. 세 발표의 순서·후보 ID·메시지 ID·90자 이내·참조 없음 확인 후 READY 및 API-18 200. 이전에는 RUN_NOT_READY. GET은 모델 호출/TTL 연장 없음.
- 같은 자료의 부분 실패는 완료 후보·공통 CALC·발표 ID를 보존하고 미완료 발표만 재개한다. 기존 9턴 세션은 새 READY로 인정하지 않으며 재분석 안내한다. 배포/롤백 전 기존 작업권·세션 drain 및 호환성 확인. 영구 데이터 변경 없음.
- 의견 생성/API-32는 #90 작업 브랜치, 선택/수정 API-19/20은 #112 머지. #21에서는 모델 비활성화 유지; 실제 FE/DEV/모델, 독립 검산 및 보안은 #58/#68 후속. #136 Draft에서는 OPEN/CHALLENGE/REPLY를 모델이 공개 검산 사실로 직접 작성하고 서버가 구조·참조·길이를 검사하고 별도 의미 검토를 거쳐 통과한 text를 그대로 저장한다. 최초 분석 실패는 기존 차단/재개, 선택형 의견 OFF/예상 오류는 `[서버 안내·AI 의견 미생성]` 표시와 기존 비차단 정책 유지. 비공개 원문·미검증 금융 주장은 노출하지 않는다. 팀 승인 및 #58/#68 최종 계약의 실제 모델 검증 전 병합 금지.
- 이전 9턴 history 또는 speeches가 3개를 넘으면 새 계약에서 무효화한 조회 상태를 반환한다. GET은 저장된 답변/TTL을 변경하지 않는다. 고객이 새 분석을 생성하면 revision 증가와 함께 기존 질문·답변·후보·발언을 초기화한다. 기존 부분 첫 발표는 동일 ID 보존; 배포 전 기존 작업·세션 drain 확인. 현재 작업 publish의 완료 조건 불일치는 내부 오류로 FAILED/AI_CALL_FAILED(retryable=true), 고객의 완료 전 GET은 RUN_NOT_READY 유지.
- 첫 발표의 EXTRA_CASH 표기는 기획 용어인 '추가 여유금'을 사용한다(카테고리 enum 변경 없음). 직접 적금 납입 및 증권계좌 입금은 실행일이 있는 검증된 옵션만 후보에 포함되며 기관 자동납입/정기이체와 구분한다. 현재 OPENING 모델 호출 횟수 및 API 응답 구조는 유지한다.

### #22 선택·수정 비교 구현 (PR 검증 전)

- API-19: 현재 후보 목록의 candidateId/revision/factPackVersion 및 planVersion=0 전송. 첫 선택·동일 선택은 revision 유지, 다른 후보 재선택은 revision 증가와 이전 미리보기 폐기. 수정 작업 진행 중 다른 후보 선택은 409 SELECTION_LOCKED. API-18에서 원안 카드들을 다시 조회할 수 있습니다.
- API-20: 기존 선택 원안에 대한 변경 항목을 items[]에 포함합니다(최소 1개, 아래 원안 복원 예외 참고). 각 항목은 lineId, amountKrw(정수 원), executionDate(날짜 또는 null)입니다. 생략 항목은 **원안** 유지이며 이전 수정안에 누적하지 않습니다. 동일 lineId 중복, 다른 후보 lineId, 임의 신규 항목은 거절합니다. 합계는 선택 원금과 같아야 합니다. 기존 생활비(LIVING/LIVING_RESERVE) 행은 원안의 서버 검산 하한 이상으로 수정 가능하며 executionDate=null 및 KEEP을 유지합니다. 하한 미달·합계 불일치는 차단합니다. 다른 필수 금융 배정액과 기관 KEEP 일정, 기존 선택 옵션/견적 및 역할 선호 검증은 그대로 유지합니다. 최초 AI 후보의 생활비 산정은 변경하지 않습니다.
- 202 접수 후 API-16 폴링: 새 revision, 동일 factPackVersion, USER_EDIT/RUNNING/impact=null. READY에서 executable=true 및 previewId가 있는 경우만 수정안 유효. BLOCKED의 impact가 있는 경우 원안/미검증 요청/차단 사유를 표시하고 수정안 적용 금지. 유효한 원안은 최신 조건 재검산 후 CANDIDATE로 적용할 수 있습니다. FAILED 또는 금융·세션 검증 문제 등 impact=null이면 비교 실패로 안내하고 원안은 유지합니다. AI 비교 OFF/예상된 모델 실패만 발생하고 검산이 성공한 경우에는 READY와 유효 previewId가 유지됩니다. 기존 API-18 후보의 VALID는 수정안의 유효성을 뜻하지 않습니다.
- 동일 수정 요청 재전송은 동일 키·본문을 사용합니다. 다시 수정할 때는 최신 revision/factPackVersion과 새 키를 사용합니다. 이전 세대 키는 409 STALE_VERSION, 같은 키 다른 내용은 409 IDEMPOTENCY_CONFLICT. 만료·타 고객 세션은 404. 이전 previewId를 재사용하지 마세요.
- 현재 구현은 재검산 가능한 기존 금융 옵션/정확한 견적과 같은 날짜의 검증된 증권 입금 감액 범위만 지원합니다. 새로운 상품·미확인 금액/날짜는 허용하지 않습니다. 모델 자유 서술 대신 서버 검증 변경 금액·용도 및 차단 안내를 표시합니다. 승인/실행 및 API-30은 #91 이후이며 이번 PR에서는 영구 저장하지 않습니다. 실제 모델 활성화 금지 유지, FE/DEV 실연동 미검증.

#### #112 리뷰 후속: 수정 비교의 FE 표시·오류·재수정

- Impact의 benefits/tradeoffs는 필드 호환을 위해 유지하며 검산된 배정액 증가/감소 및 주의사항일 뿐 금융상 좋고 나쁨을 평가한 결과가 아니다. 화면은 changes[].deltaKrw의 부호로 늘어난 항목/줄어든 항목/실행일 변경을 표시하고, 차단 사유 및 실행 전 확인 안내는 별도로 표시한다. 예: 증권계좌 입금 100원 감소와 추가 여유금 100원 증가는 둘 다 사실의 변화다. 이자/수익률/자산점수의 유불리를 추정하지 않는다. `benefits`를 '좋아지는 점', `tradeoffs`를 '감수할 점' 또는 성공/실패 색으로 직접 렌더링하지 않는다. 양수/음수/0을 중립적인 제목으로 구분한다. `executable=false`이면 변화가 검산 결과가 아닌 수정 요청값임을 표시하고 확정 금지한다. 서버 주의사항 및 `issues[]`는 별도로 표시한다.
- API-20 JSON 본문이 해석된 뒤 필수/추가 필드·lineId·정수 금액/범위·날짜·버전 형식·중복 항목 오류는 422 INVALID_EDIT로 통일한다. JSON 파싱 실패·필수 헤더 누락 등 공통 요청 오류는 400(COMMON_400), 유효 형식의 오래된 버전은 409 STALE_VERSION. 422는 수정 화면 입력/배분 조건을 재확인하도록, 400은 요청 형식/헤더를 확인하도록 안내한다. 409는 최신 세션/버전 재조회. 비동기 검산에서의 INVALID_EDIT는 HTTP 202 접수 후 API-16의 BLOCKED와 issue/impact로 확인한다. 정상적인 DTO 오류는 접수 전에 422이며 revision/기존 결과를 변경하지 않는다.
- 수정은 선택 원안 기준으로 매번 재계산한다. 직전 수정안을 화면 기본값으로 표시하더라도 제출 시 원안과 비교하여 변경된 모든 항목을 다시 전송한다. items는 최소 1개이며 빈 배열은 422 INVALID_EDIT이다. 유효한 기존 행의 원안과 동일한 금액·실행일 제출은 허용하므로 실제 변경이 없어도 전체 검산과 최신 세션·작업권 검증에 성공하면 READY/executable=true 및 새 previewId, changes=[]를 반환한다. 이전 수정안을 모두 원안으로 복원하는 경우 기존 원안 행 1개 이상을 원래 금액·실행일 그대로 보내 최신 미리보기를 생성할 수 있다. 다른 원안 동일 행은 생략한다. 차단/실패 상태에서는 실행 가능 미리보기로 표시하지 않는다. 예: 원안 생활비 500/여유금 200/증권 입금 300(합성 원 단위). 첫 수정 여유금 300/증권 200, 두 번째 화면 여유금 250/증권 250이면 두 변경 행을 모두 제출한다. 증권 250만 전송하면 여유금은 원안 200으로 돌아가 원금 합계 불일치로 차단될 수 있다. 직전 유효 impact.edited를 초기값으로 사용하되 모든 변경 행을 원안과 대조하여 다시 전송한다. FE #45 담당자와 실제 화면/연동 확인 필요.
- 12/06 승인된 수정 비교 정책: Java 검산 성공 및 최신 세션·자료·작업권 확인이 유효 미리보기 발급의 조건이다. 등록표 activation_allowed=true 및 AI_CHAT_PROVIDER=openai(활성 공급자)일 때만 common.compare를 호출하고 응답 형식·참조를 검증한다. AI OFF(등록표 잠금 및 AI_DISABLED 포함)는 별도 시스템 안내 없이, 공급자 실패·빈/잘못된 모델 응답은 비차단 안내와 함께 서버 검산 결과를 READY/executable=true/previewId로 반환한다. 사전에 OFF로 판단한 경우 모델 호출을 생략한다. 실제 호출/응답 실패에만 기존 tradeoffs에 서버 고정 안내를 추가하고 issues는 비워 두며 모델 원문·오류 상세를 공개하지 않는다. 화면의 증감은 changes에서 렌더링하고 tradeoffs 중 감소 항목의 description과 일치하지 않는 문장은 별도 안내로 표시한다. 검산 실패, 서버 요청 계약 오류, 만료/원천·버전 변경 및 작업권 상실은 성공으로 바꾸지 않는다. 최초 후보 생성은 여전히 승인된 실제 모델을 필요로 하며 자동 Mock 전환 없음. 등록표와 실제 배포 환경은 변경하지 않는다.
- **FE 안내:** READY + executable=true + previewId가 있으면 기존처럼 유효 미리보기입니다. 증감·일정 변경 목록은 `changes`만 사용합니다. `tradeoffs`에서는 `changes`의 음수 deltaKrw 행의 `description`과 정확히 일치하는 문장을 제외하고 나머지 문장을 별도 일반 안내로 렌더링합니다(실행 전 조건 확인, 실제 모델 호출/응답 실패 등). OFF에서는 별도 비활성화 안내를 반환하지 않으며 변경 없는 정상 비교의 `tradeoffs`는 빈 배열일 수 있습니다. 실제 모델 호출/응답 실패 안내는 차단 오류가 아닙니다(issues=[]). `issues`는 별도 오류로 표시합니다. 비교 결과는 ON/OFF와 관계없이 '서버 검산 기준'으로 표시하며 모델이 작성한 설명으로 표기하지 않습니다. 금융 검산 실패·자료 변경·만료는 기존 차단/재분석 안내를 따릅니다. 모델 비교가 성공해도 공개 문장은 검산값 기반 서버 문장입니다. 모델 응답 생성/표시 정책은 별도 #58/#68 검증. 프론트에 API 키나 ON/OFF 제어를 추가하지 않습니다.
- **변경 없음 / 원안 복원 (현행 서버 계약·FE 권장, 담당자 연동 확인 필요):** 최초 수정 화면에서 금액·실행일을 바꾸지 않았고 현재 선택 원안이 READY이며 수정 미리보기가 없는 경우에는 API-20을 호출하지 않고 원안 상세로 돌아갑니다. 최종 적용의 원안 경로(API-30 source=CANDIDATE)는 #91 구현 및 검증 후 연결합니다. 이미 현재 유효한 미리보기와 동일한 값이면 새 비교를 반복 요청하지 않습니다. 이전 수정안/차단·실패 결과가 있는 상태에서 원안을 바로 적용할 때에는 최신 revision으로 CANDIDATE를 보내고 previewId는 생략합니다. 원안과 동일한 새 비교 미리보기를 명시적으로 만들고 싶을 때만 아래 API-20 절차를 사용합니다. 이전 previewId를 재사용하지 않습니다. API-20은 items가 최소 1개 필요하므로 현재 버전과 새 멱등 키, 원안 행 1개 이상(lineId·원래 amountKrw·원래 executionDate)을 보내고 서버 READY/새 previewId를 확인합니다. 실행 중에는 기존 잠금 규칙을 유지합니다. 원안과 동일한 유효 요청은 오류가 아니며 changes=[]일 수 있고, OFF 또는 모델 정상 응답이면 benefits=[]/tradeoffs=[]가 정상입니다. 화면에는 필요한 경우 '변경 사항 없음'으로 표시합니다. 실제 모델 호출 실패 안내는 기존대로 별도 표시합니다.

**의견 RUNNING 의미:** 접수된 쌍의 유효 작업권을 뜻하며 워커가 실제 실행 중임을 보장하지는 않습니다. 접수 후 서버 재기동 등으로 실행 인계가 누락되면 작업권 만료 후 FAILED로 조회됩니다. 저장된 반박은 보존하며 최신 API-16 버전·새 멱등 키로 재시도하세요. 동일 키의 유효 작업 재전송은 중복 실행하지 않습니다.

**API-32 요청 키 안전 한도:** 임시 분석 세션별 신규 의견 멱등 키 최대 128개. 매 폴링은 API-16 GET을 사용하고 같은 네트워크 재전송에는 기존 키를 사용하세요. 429 OPINION_REQUEST_LIMIT이면 새 의견 요청 자동 반복을 멈추고 기존 의견 조회 및 배분안 선택/수정은 유지합니다. 기존 키의 유효한 재전송과 충돌 검증은 그대로입니다.

### #91 최종 적용·취소 연동 (PR 검증 전)
| 행동 | 호출 | 요청/응답 |
| --- | --- | --- |
| 원안 적용 | POST /api/v1/runs/{runId}/apply | salaryId, revision, factPackVersion, expectedPlanVersion=0, candidateId, source=CANDIDATE. previewId 필드 생략. 수정 BLOCKED/FAILED 이후에도 검증된 현재 원안과 최신 버전으로 적용 가능. |
| 수정안 적용 | 같은 API | source=PREVIEW, 최신 READY의 executable=true 및 previewId, 현재 후보 ID·세대. |
| 적용 성공 | 200 Plan | 실제 planId, version=1, status=READY_FOR_CONFIRMATION, approvalId=null. API-27 조회 후 #57 승인 화면. 승인/이체 성공으로 표시하지 않음. |
| 전체 분석 취소 | DELETE /api/v1/runs/{runId} | 본문 없음; 200 {runId,cancelled:true}. 분석·수정·의견 작업 진행 중에도 취소 가능. 홈/뒤로가기/수정 화면 닫기에는 호출하지 않음. |
- API-30은 별도 멱등 키 없이 동일 URL 및 동일 정규화 본문으로 재전송한다. 적용 결과의 planId를 다시 받을 수 있다. 성공한 runId는 API-16/18에서 404. 다른 요청은 APPLY_CONFLICT, 기존 급여는 PLAN_REAPPLY_BLOCKED, 검산/활성 작업 문제는 PLAN_NOT_EXECUTABLE. 오류 시 최신 상태를 다시 조회하고 실제 적용 성공 전 화면 이동/성공 표시 금지.
- API-31 중복/만료/타 고객은 404 RUN_NOT_AVAILABLE. 늦은 모델 응답은 저장하지 않으며, 이미 적용된 영구 계획 취소 API가 아니다.
- API-24/27의 KEEP은 기존 기관 일정 정보이며 수동 실행 버튼을 만들지 않는다. 생활비 사용/잔여 미확인값은 null 표시. #23 3차의 검증된 금액만 표시. FE 실연동은 담당자 확인 필요.

- #91 리뷰 반영: 의견 RUNNING만으로 적용을 차단하지 않습니다. 최초 분석/수정 비교 작업이 RUNNING 또는 pending이면 차단합니다. 수정 BLOCKED/FAILED에서는 원안 적용 버튼과 수정안 적용 버튼을 분리하고, PREVIEW는 최신 READY/executable=true/previewId에서만 활성화합니다. 적용·취소 성공 후 해당 runId의 폴링 및 늦은 의견 결과 표시를 중단합니다.

### #57 승인 및 실행 전 확인 (구현 PR)
- API-21: 최종 적용 후 `POST /plans/{planId}/approvals`에 기존 계약의 `planVersion`, `confirmed:true`, 최신 API-27 견적별 `confirmedQuotes`를 전달한다. 같은 Idempotency-Key/같은 요청은 기존 승인(200), 신규 승인 201이다. 견적 변경/만료 시 최신 상세 조회와 재승인. KEEP 항목은 실행 대상이 아니다.
- API-29: `POST /plans/{planId}/items/{itemId}/execution-check`에 승인 ID, 현재 계획 버전, 요청 출금액(대출은 원금 별도)을 전달한다. READY의 `checkRef`만 후속 실행 요청에 사용한다. 최대 5분, 견적 만료/일자 경계 이전까지 유효하며 새 확인 발급 시 이전 확인값은 무효화된다. BLOCKED/NEEDS_REVIEW에는 실행 확인값이 없다. 실제 모의 실행은 #92 구현 이후 가능하다. 기존 응답 구조 변경 없음.

### API-22/23 모의 실행 (#92 구현 PR)
- API-29 READY의 최신 checkRef와 approvalId, planVersion, requestedKrw(총출금액), confirmed=true 및 Idempotency-Key를 API-22에 전달한다. 신규 202는 접수이며 성공이 아니다. 동일 키/동일 본문은 200 기존 결과, 키를 바꾸어 중복 실행하지 않는다.
- 반환 executionId로 API-23을 조회한다. PENDING/UNKNOWN은 기존 ID 재조회, EXECUTION_IN_PROGRESS 409의 error.executionId 사용. FAILED/DEFERRED는 최신 확인/필요 시 재승인 후 새 요청. SUCCEEDED/PARTIALLY_SUCCEEDED는 실제 성공액 및 잔여액 사용. 성공 증권 입금 후만 후속 안내(매수 아님). API-24/25/27/26 재조회로 실제 원천 출금/잔여액 표시. 요청/성공 응답 필드는 유지하되 공통 오류 DTO에 선택 필드 error.executionId 추가(API 변경, 호환 가능한 확장). 위 승인 및 항목별 모의 실행 절의 202 직후 조회와 오류 예시를 따른다.

### #23 3차 홈·캘린더 연결 (12/06, PR 검증 전)
- 생활비 막대는 회색 reservedKrw(미납 예정), 초록 remainingLivingKrw(자유 잔여), 빨강 spentKrw(적용 이후 순사용) 순서. 세 값이 모두 확인된 경우에만 표시하고 합계는 LIVING_RESERVE 배정액과 일치한다. 0은 실제 확인값; null은 확인 중. 기존 계획 총액·추가 여유금을 대체로 표시하지 않는다.
- 현재 확인 급여의 적용안이 없더라도 과거 미실행 목록은 유지하고, 급여 배너를 과거 계획으로 대체하지 않는다. 계획 상세의 견적이 UNKNOWN이면 실행 승인 근거로 사용하지 않는다.
- 부분 기관 지급과 카드대금은 검증된 잔여 일정만 표시. #92 실행 이후 GET /dashboard, /calendar, /plans, /plans/{planId} 재조회 검증 필요. 계약 구조 변경 없음.


**12/07 PLAN 교정 소진 직후 중단 복구:** API-16에서 유효한 최초 분석의 작업권이 만료되고 이미 교정 3회 소진이 저장된 경우 `FAILED`, `AI_CALL_FAILED`, `retryable=true`로 반환합니다. API-16은 고객→세션 행 잠금으로 이 중단 상태를 확정해 저장할 수 있습니다. 조회는 모델을 호출하거나 세션 만료를 연장하지 않습니다. 같은 runId에 동시에 여러 조회를 보내지 말고 이전 응답 완료 후 다음 폴링을 진행하세요. FAILED/READY 등 해당 화면의 대기 종료 상태에서는 불필요한 폴링을 중단하고, 의견 등 별도 진행 상태가 있으면 기존 의견 조회 정책을 따릅니다. 기존 1~2초 폴링 간격을 강제 변경하지 않으며 동시 부하·잠금 대기 시간은 실제 DEV에서 별도 확인합니다. 고객이 재시도를 선택하면 기존 방식대로 API-15를 최신 revision/planVersion 및 **새 멱등 키**로 호출합니다. 조회 전에 이미 새 키로 접수해도 같은 실패 복구 후 즉시 재시도됩니다. 응답 유실은 동일 키로 확인하며 이 키로는 소진된 한도를 초기화하지 않습니다. 기존 완료 후보·공통 계산·고객 답변을 보존하며 UI 응답 필드 변경 없음. 활성 작업의 RUNNING과 원천 변경 NEEDS_REANALYSIS, 일반 미완료 작업 인계는 기존대로 처리합니다.

### #141 분석 중 대출 견적 만료 (구현 PR)
- 금융 원천의 기준시각과 실제 견적 만료시각은 별개입니다. 유효기간 정각부터 만료이며 새 견적을 임의 생성하거나 유효기간을 늘리지 않습니다.
- 분석 공통 입력에서 유효하게 제공한 견적이 만료되면 기존 API-16 `NEEDS_REANALYSIS` 상태로 반환합니다. 질문, 이전 후보/발언/의견/수정 미리보기를 모두 숨기고 이전 선택값을 폐기하세요. 기존 SETUP_INCOMPLETE issue와 안내 계약을 재사용합니다. API-18은 409 RUN_NOT_READY, 기존 API-15/17/19/20/32 요청은 409 STALE_VERSION, 적용은 409 APPLY_CONFLICT 등 각 API의 기존 오류 계약을 따릅니다.
- 동일 요청/기존 작업권 재시도 대신 고객 확인 후 최신 API-14 → API-15 흐름으로 새 분석을 시작합니다. 활성 작업권이 아직 있다면 기존 RUN_ALREADY_RUNNING 처리/재조회 또는 명시 취소를 따릅니다. 새 분석에서는 만료 견적에 의존한 상환 옵션·확정 비용 효과를 제공하지 않습니다. 화면·REST 필드 추가 없음. 이미 적용한 계획의 승인/실행 전 최신 견적 검증은 기존대로 유지합니다.

### #149 회원가입 추가 계약 (FE #75, 검토용)

- 로그인 화면의 회원가입 → POST `/auth/signup` (API base /api/v1), body `{loginId,password,name}`. 인증 헤더 불필요. 시나리오/금액/고객 ID/비밀번호 확인을 서버로 보내지 않는다. 대문자 영문·숫자 ID 1~10자, 비밀번호 8자 이상/UTF-8 72바이트 이하, 닉네임 1~100자(공백만/제어 문자 금지). 비밀번호 확인은 FE 내부. 예약 ID는 사용 불가. 번호 API-33 및 화면 계약은 FE 합의 대기.
- 200 LoginData: accessToken, tokenType, expiresIn, user(id/name). 브라우저 Cookie 및 accessToken=null, 기존 요청은 Bearer. 기존 로그인 성공 흐름으로 연결 후 API-01의 실제 진입 분기 이용; 동의/설정은 새로 진행. 가입 응답에는 시나리오 번호/금융 데이터가 없다. 400 입력 오류, 409 LOGIN_ID_UNAVAILABLE(예약/중복), 429 SIGNUP_LIMIT_REACHED(전체 가입 정원) 또는 SIGNUP_RATE_LIMIT(잠시 후 재시도, 자동 반복 금지), 503 PAYDAY_TEMPORARILY_UNAVAILABLE. 응답 유실은 신규 가입 성공을 추정하지 말고 동일 ID로 로그인 안내. 기존 계정 전환 시 캐시/폴링/임시 상태 정리.
- **현재 실제 가입은 비활성:** 수정 P02~P05 확정 및 당일 검증 번들/운영 승인 전 503. Mock만 연결 가능, 실제 성공으로 기록하지 않음. P01은 발표 PAYDAY 고정 계정, 나머지 공용 계정은 #70 승인된 운영 절차에서만 비활성화. 실제 GPT는 #120/#58/#68, FE가 직접 모델/키를 호출하지 않는다. [구현·검증 가이드](SIGNUP_IMPLEMENTATION.md).

- #151 리뷰 후속: 회원가입 아이디는 서버 자동 대문자 변환 없음. FE에서 대문자·숫자 입력만 허용하거나 명확히 안내(자동 변환 여부는 기존 로그인 UI와 합의). API-33 및 자동 로그인은 기존 LoginData 응답 재사용 제안으로 FE #75의 계약 확인 필요. 429가 Gateway에서 반환되는 경우 JSON 공통 응답이 아닐 수 있어 HTTP 상태 자체도 처리. 503은 가입 준비 중/중지 상태로 표시하며 기존 로그인 경로 제공. 승인된 당일 자료·Gateway/GPT 운영 통제 전 실제 가입은 OFF.

- #151 추가 운영 리뷰: 429 `SIGNUP_RATE_LIMIT`은 WAS 전체의 일시 제한 또는 Gateway의 요청 제한일 수 있어 특정 회원만의 오류로 단정하지 않는다. 잠시 뒤 수동 재시도 안내, 자동 연속 호출 금지. `SIGNUP_LIMIT_REACHED`는 전체 체험 정원으로 별도 안내한다. 실제 가입 OFF/자료 로딩 실패는 503(고객에게 내부 자료/SQL 상세를 노출하지 않음). 예상하지 못한 500은 공통 오류로 표시한다. 운영 접근·비용 한도 및 당일 자료 승인 전 실제 공개 연동은 미완료. [가입 운영 게이트](SIGNUP_IMPLEMENTATION.md) 참조.

### #152 팀 확정 급여 잔여액 정책 (12/07 · 신규 배포 검증 대기)

- 12/08 촬영부터 신규 원금 산식을 사용하기로 확정. P01 실제 입금 `amountKrw=3200000`, 이미 사용 100000, 기타 수입 100000은 제외, 배분 상한 `selectableMaxKrw=3100000`. 기존 345만원 계좌 잔액은 유지. 기본 전망 필수 205만원/선택 105만원, 최대 전망 필수 215만원/선택 95만원, 질문 SKIP은 기본 유지. 최종 실제 응답 및 후보는 최신 SHA CI/GPT 검증 후 사용.
- 주요 배분 금액은 API-13 `selectableMaxKrw`, 실제 입금액 `amountKrw`와 별도 표시. 0은 신규 선택 불가, null은 확인 필요; 다음 회차/새 급여 확인 뒤 이전 급여를 선택하지 않는다. 대시보드 availableSalaryId 자체는 선택 한도를 보장하지 않으므로 API-13을 확인한다. ALREADY_PLANNED이면 기존 계획으로 이동.
- API-14/재개/적용도 동일 서버 한도 사용. 신규 `unallocatedKrw`는 확인된 보유 급여 - 선택 원금(소비된 급여는 포함하지 않음; 출금 제한 보유분은 있을 수 있음). 예: P01 290만원 선택 → 20만원 미배분. 기존 영구 계획의 저장값은 변경하지 않는다. 구 정책 임시 세션은 NEEDS_REANALYSIS, 재개/선택 불가. 새로운 원금 및 요청 키로 API-14 재요청하고 이전 run 후보/수정/캐시를 재사용하지 않는다.
- API 필드·경로 추가 없음. #26/#68과 연계. #141/#70 배포·세션 호환 및 동일 SHA 검증 필수. 기존 320/115/105 설명은 #152 이전 역사 기준이다. 수정 P02~P05는 확정 데이터 및 별도 검산 후 반영.

## #140 PWA 급여 알림 (FE #82, 작업 브랜치)

기존 `src/api/push.ts`의 4개 API 및 공통 envelope를 유지한다. 5초 heartbeat, 동일 clientId 증가 sequence, 기기별 알림 UUID ACK, 앱 활성 시 내부 알림, 모든 탭 비활성 15초 초과 또는 명시 비활성 이후 미확인 건에만 시스템 푸시. VAPID 미설정/OFF는 기존 UI·세션과 무관. 앱 자체 급여 배너 및 시스템 푸시 동의를 혼동하지 않는다. [상세 계약/시연 테스트](PUSH_IMPLEMENTATION.md). 실제 브라우저·기기 검증 전 연결 완료로 표시하지 않는다.

- #154 리뷰 반영 / 최종 FE 일괄 공유 대상(미전달): API-34~37과 FE #82 계약을 확정하고, 신규 기기 등록 429 `PUSH_DEVICE_LIMIT_REACHED`(즉시 반복 재등록 금지)와 기존 403 소유권 오류를 구분한다. 기존 금융 화면과 로그인 세션에는 영향 없이 처리. 5분 신규성 창·60초 TTL, ACK/로그아웃/계정 전환을 합의하고 실제 HTTPS 기기에서 검증한다. BE 병합과 실제 PWA 활성화·촬영 채택은 별도.

### #155 급여 설정 재진입 (API-38)

- 화면 진입 시 GET `/api/v1/settings/payroll` 호출. 저장 행 존재(`configured=true`)는 최초 완료와 별개다.
- 초기값은 저장값 → 추천값 → 직접 입력. `notifications=false`는 반드시 유지(`|| true` 금지); null만 미확인으로 처리하고 알림 미확인은 명시 동의 전 OFF. 기존 회사명 null은 토큰을 복원하지 않고 추천/직접 입력.
- 조회 실패는 신규 고객으로 취급하지 말고 재시도 및 저장 차단. `configured=false`는 정상 미설정이며 필드 null. 저장 계좌 참조가 null이거나 현재 목록에서 선택 불가면 재선택 안내(알림 OFF 등 다른 저장값 유지); 기존 CALENDAR_DAY 등은 읽되 새 PUT은 기존 PREVIOUS_BUSINESS_DAY 계약 유지.
- GET 응답의 `configured`는 저장 행 유무, PUT 응답에는 추가하지 않는다. 고객 확인 이후에만 PUT, 기존 API-11 완료 검증 유지. DEV/FE 연동 확인 별도.

### #157 신규·기존 급여 배분 가능 여부 선계산 (12/08 변경)

신규·기존 급여 배분 카드 및 원금 선택 화면에서 `GET /api/v1/salaries/{salaryId}?includeRecommendation=true`를 사용한다. 일반 상세는 opt-in 없이 조회 가능하며 `selectableMaxKrw`는 변경하지 않는다.

- `requiredReserveKrw`: 새로 확보할 생활비 및 필수 금융 배정 합계(미확인/미계산 null).
- `allocatableSurplusKrw`: max(0, 선택 상한 - 필수 확보액), 미계산 null.
- `allocationRecommended`: 검산된 원금 상한이 20만원 이상이고 필수 배정 예상액 이상이면 true. 추가 여유금 하한은 없다. 신규 입금 축하 자체와 배분 버튼을 구분한다. `allocationRecommendationStatus`는 미요청, 미확인, 부족, 원금 기준 미만 등 진단 상태. 최종 분석 검증을 대체하지 않는다.
- 20만원은 전체 배분 원금의 하한이다. 확인되지 않은 원천을 0원으로 간주하지 않는다. 조회 미요청 또는 선택 상한 자체가 20만원 미만이면 무거운 선계산 생략.
- 프론트는 유효한 신규·기존 급여 ID가 확정된 경우에만 조회하고 일반 상세 query와 별도 key 사용. React Query 동시 요청 중복 제거, 자동 폴링 금지, 화면 진입/기관 동기화/급여·지출·설정·실행 변경 시 무효화 및 재조회. 권장 결과를 장기 저장하지 않고 실제 배분 전 기존 한도 검증 유지. 서버 공유 캐시는 설정/지출 갱신 시 오권장 위험을 피하기 위해 사용하지 않는다.
- 금융 자료 기준은 검증된 sourceAsOf(시연 날짜 포함). 다음 보정 급여일은 제외. 기존 분석과 동일한 계좌별 보수적 계산을 적용하며 미확인 기타 잔액·장래 유입은 차감 근거로 인정하지 않는다. 확인된 기납부/미납 및 정기이체는 기존 검산 경로 재사용. 절감 가정/AI 선택지는 적용하지 않는다.
- P01 기존 촬영 동작과 별도 합성 잔여 급여 검산. DB·인프라 변경 없음. 실제 DEV 연동과 팀 기준 합의는 별도.

## #64 최종 FE 연동 확인

#86 공통 auth/client를 재사용하고 별도 Bearer를 생성하지 않는다. 로그인/가입 성공 파서는 Cookie/Bearer 분기, 새로고침 인증 확인, 로그아웃 및 고객별 캐시/폴링 정리. 가입·PWA는 별도 운영 승인 전 OFF. API-38 false/null/오류 보존 및 API-13 신규·기존 급여 공통 권장 조회. #150 자유 표현 후보 미병합. [브라우저 계약](BROWSER_SESSION.md). 실제 최종 FE/DEV 검증 및 팀 일괄 전달은 별도.

## #139 약관 API 연동 (신규 계약 활성화 전)

[약관 계약 및 FE 연동 순서](TERMS_CONTRACT.md) 참조. 문서의 `enforced=false`이면 기존 계약으로 동작한다. ON에서 문서 조회 → 서비스 약관 POST → 세 기관 API-02(문서별 version/hash/scopes) → 상태 ready 및 현재 기관 consentId 세 개 → 기존 API-03/04. 기관별/서비스 철회는 accepted=false 및 새 멱등 키, 조회·재동의는 상태 API 확인. `active`가 과거 접수의 결과인지 현재 효력인지 구분한다. 실제 문안·보유기간·운영 경로 확정 전 공개 체험/활성화 금지. 기존 FE 및 인프라 코드는 이 PR에서 변경하지 않음.

### #139 리뷰 후속 — 약관 개정 충돌과 활성화

신규 계약 ON에서 서비스/기관 POST에 정상 형식이나 현재 문서와 다른 version/hash를 보내면 HTTP 409 `TERMS_DOCUMENT_CHANGED`를 반환한다. 400 `COMMON_400`(필수 해시 누락/형식 오류) 및 422 `INVALID_SCOPE`(허용되지 않은 범위)와 구분한다. 409 개정 충돌은 문서/현재 상태 재조회 → 최신 원문 표시 → 고객 명시적 재동의 → 새 요청 키 순서로 복구한다. 자동 동의/자동 전송 금지. 임의 해시도 같은 충돌 코드이므로 실제 개정이 발생했다고 단정하지 않는다. OFF의 기존 계약은 그대로 유지한다. 기관명/동의 제목 사용 승인 및 실제 문안 확정 전 신규 계약 활성화 금지. 정식 시연 전에는 #120에서 승인된 GPT 설정과 약관 문안이 일치하는지 운영 체크리스트에서 확인한다. 약관과 AI 활성화는 코드상 독립이며 공급자 불일치를 운영에서 방지한다. 실제 FE 구현은 이 PR 범위 밖이다.


### #136 F18 실제 AI 발언 (누적 Draft)

> **이전 설계 이력 — 아래 제한 문법/7·19회 총호출 설명은 12/07 자연어 원문 보존 통합 Draft에서 대체됨. 최신 절이 우선한다.**



API-16 `speeches[].message` 및 API-32 요청형 의견에서 실제 모델 작성·검증된 문장을 표시합니다. 세 OPENING(90자 이하) 후 선택 가능, 고객이 요청한 쌍만 CHALLENGE/REPLY(각 120자 이하) 생성하며 기존 ID/seq/참조·캐시/재시도 정책 유지. `evidenceSummaries`는 공개 검산 논점이며 내부 ID는 공개하지 않습니다. OFF/예상 실패에서 `[서버 안내·AI 의견 미생성]`으로 시작하는 문장은 실제 캐릭터 AI 답변이 아닌 비차단 서버 안내입니다. FE는 말풍선/배지에서 이 안내를 모델 성공으로 표현하지 않고 문구 전체를 표시합니다. REST 필드·타입과 DB 물리 구조 변경 없음. 기존 세션 및 활성화 잠금의 배포 위험은 #141/#70 게이트와 #135~#137 최종 재승인 절차를 따릅니다. FE #44의 과거 고정 9턴 기준 대신 최신 F18을 사용하며 FE 실제 연동은 미확인입니다.


## 12/07 자연어 원문 보존 — #135~#137 통합 Draft (최신, 이전 제한 문법보다 우선)
- 모델 작성 설명/발언을 검토 후 문자 그대로 표시한다. 조사·명사구·문장 어미를 강제하지 않는다. 미검증 발언을 임의 서버 대사로 대체하지 않는다. OPEN 90자, 반박/재반박 120자 및 참조/고정안 유지.
- `speeches[].source` 선택 필드: MODEL_AUTHORED는 AI 말풍선, SERVER_MODEL_OFF/SERVER_MODEL_ERROR는 캐릭터 대사와 분리된 서버 안내. 구 세션에서 필드가 없으면 기존 표시/안내 prefix로 구분하고 실제 AI 성공으로 단정하지 않는다.
- API-16의 `impact.aiExplanation`은 선택적 AI 비교 원문 객체(`changes[{lineId,text}], benefits[], tradeoffs[]`). 검토 통과 시에만 존재하며 OFF/예상 실패/검산 차단은 null. 기존 `impact.changes`의 금액 증감/날짜, benefits/tradeoffs의 중립 증감과 서버 안내는 그대로 유지한다. AI 문장을 금융 수치나 실행 승인으로 사용하지 않는다. FE 계약 변경은 추가 필드만이며 실제 FE 연동 및 팀 승인 전 Draft.
- 별도 의미 검토 요청을 도입한 미승인 설계이므로 생성 기본 7/최대 19회 외에 정상 3/15회 검토 호출이 추가된다. 공급자 총 정상 10/34회(질문/CALC/교정/수정 비교 제외), 수정 비교 정상 2회. 재승인·비용·실제 품질/실패율 검증 전 활성화·머지 금지. 기존 개발/DEV 변경 없음.

### FE 전달 목록 — #135~#137 (실제 연동 전 Draft)
- API-16/32: source=MODEL_AUTHORED이면 원문 그대로 말풍선, SERVER_MODEL_OFF/ERROR이면 별도 서버 안내. 구세션 source 미포함은 기존 prefix로 구분. `message` 및 모든 AI 설명은 React 문자열/텍스트 노드로 렌더링(예: white-space: pre-wrap); HTML/Markdown 실행·dangerouslySetInnerHTML 금지. 비교 기호·줄바꿈·조사·어미를 임의 변경하지 않는다.
- API-16/18: 후보 advantages/drawbacks/finalReason과 premises는 받은 문구를 사용하고 서버 금융 행/효과와 별도 표시. premises에는 모델 원문과 인용 여부에 관계없이 유지되는 필수 서버 전제가 함께 포함된다(동일 문자열만 중복 제거). READY 이전 또는 FAILED인 OPEN은 성공 대사/후보로 꾸미지 않는다. 기존 재분석·재시도 안내 및 완료 체크포인트 정책 유지.
- API-16/20: impact.aiExplanation.changes[].lineId로 해당 검산 행 연결, text/benefits/tradeoffs는 별도 AI 설명. 기존 changes.deltaKrw/description, benefits/tradeoffs 서버 안내, previewId/executable과 issues는 기존 규칙. aiExplanation=null/미포함이면 AI 영역 생략(OFF 또는 검토 실패를 가짜 AI 문장으로 채우지 않는다).
- 신규 검토 거절 코드와 교정 안내는 내부 전용이며 FE에 노출되지 않는다. READY 대기 시간이 늘 수 있어 기존 상태 폴링·실패/재시도 UX와 실제 소요시간을 함께 검증한다. 실제 변경 전달/FE 작업은 팀 합의 후 진행.


### 12/08 #150 통합 및 FE 연결 주의 (Draft)
새 공개 표현 계약의 미확정 세션은 presentationPolicy 표지가 없으면 NEEDS_REANALYSIS. 이전 서버 작성 발언을 새 AI 발언으로 재사용하지 않는다. API-14에서 유효 원금과 새 키로 재진입한다. 확정 배분 계획·실행 이력은 유지. 화면은 source=MODEL_AUTHORED만 캐릭터 말풍선, SERVER_MODEL_OFF/ERROR는 별도 서버 안내, source 누락/알 수 없는 값은 AI 작성으로 표현하지 않는다. impact.aiExplanation은 검증 통과 모델 원문만 별도 표시한다. AI 문장에 HTML/Markdown 실행 금지. 기존 금융 검산 설명·오류 메시지는 서버 안내로 구분한다. 배포/등록표 재승인 전 Draft 유지.

## #197 발표 실제 AI 접근 및 예산 (Draft 후보)

- 학생 Mock은 FE에서만 동작한다. 실제 AI 권한은 화면 모드/URL/헤더가 아니라 인증된 내부 고객 ID로 판정한다. 일반 로그인/가입, 조회, 기존 금융 검산·적용 API는 변경하지 않는다.
- POST start/answers/opinions/revisions의 새 작업권 접수: 403 `AI_ACCESS_DENIED`(비승인), 429 `AI_BUDGET_EXHAUSTED`(요청·전송·토큰/비용 예약·동시성 한도), 503 `AI_DISABLED`(중단/만료) 또는 `AI_BUDGET_UNAVAILABLE`(장부 오류). 기존 공통 실패 응답 유지. 비인가 사용자에게 계정 목록이나 잔여 한도를 노출하지 않는다.
- 이미 202를 받은 뒤 위 사유로 중단되면 폴링의 Run 또는 의견 issue에 동일 코드와 retryable=false를 제공한다. 자동 재시도/새 세션 생성으로 우회하지 않는다. 기존 저장 후보·계획·실행 및 Java 검산 경계는 유지한다. 운영자가 권한/장부 상태를 확인한 뒤 수동 재접수한다.
- 동일 고객의 QR/PC/재로그인/새 run은 같은 장부를 사용한다. #196 초대 인증 및 세션 폐기는 별도. [운영 후보안](../ai/PRESENTATION_AI_BUDGET.md)의 배포 게이트를 충족하기 전 활성화하지 않는다.

- #197 리뷰 후속: 신규 접수 이후 원금/자료 부족이나 실행기 거절은 요청 횟수에 포함될 수 있지만 실제 공급자 전송이 없으면 토큰·비용 차감은 없다. 공급자/등록표가 처음부터 OFF이면 기존 Java-only 흐름 유지. 429/503에서 무조건 자동 재시도하거나 새 세션을 만들지 말고 운영자 확인 안내를 제공한다. 이 내용은 연동 계약 후보이며 실제 FE 적용/팀 전달/DEV 검증은 별도다.

## #196 발표용 간편 인증 (FE #150 · API-44 번호 제안)

- 학생용 /demo는 실제 서버/API를 호출하지 않는다. /judge만 아래 인증 경로 사용. 일반 로그인/회원가입은 기존대로 유지.
- QR: /judge#invite=<opaque token>에서 fragment를 메모리로 읽고 즉시 URL에서 제거. 브라우저 저장소/로그/분석 도구/SW 캐시에 저장하지 않음. PC: 12자리 코드 입력(4-4-4, ASCII 공백/하이픈/대소문자 정규화). I/L/O/U 및 Unicode 유사 문자 치환 금지.
- POST /api/v1/auth/demo-invite/exchange, Content-Type: application/json, X-Payday-Browser: 1, 브라우저가 전송하는 승인 HTTPS Origin 및 제공된 Sec-Fetch-Site=same-origin, credentials: include. Authorization 헤더는 보내지 않는다. 본문은 kind=QR 또는 PC_CODE, credential 두 필드만. GET/미리보기/새로고침은 교환하지 않는다.
- 성공: 기존 LoginData (tokenType=Cookie, accessToken=null, user, expiresIn). 새 토큰 저장 금지. 기존 세션 복원 및 API-01 next 유지. 약관/기관 연결·설정·승인 자동 완료 금지.
- 기존 세션 쿠키 존재(만료 포함) 409 DEMO_INVITE_SESSION_CONFLICT: GET /auth/session 확인, 기존 계정 유지 또는 명시적인 전환 확인 후 POST /auth/logout, 이전 상태/캐시/비동기 요청 정리 후 교환. 새로고침은 GET /auth/session으로 복원. 다른 계정에 암묵적으로 전환 금지.
- 401 DEMO_INVITE_INVALID: 만료·사용·잘못된 값 공통 안내 및 진행팀 재발급. 일반 API의 전역 401 로그인 이동을 이 교환 응답에 그대로 적용하지 않는다. 400 형식, 403 출처/헤더, 429 DEMO_INVITE_RATE_LIMIT(또는 Gateway 비JSON 429), 503 TEMPORARILY_UNAVAILABLE(OFF/장부·잠금·DB 장애) 구분. 자동 재전송 금지. 요청 응답 유실 시 세션 조회로 성공 여부를 확인한 뒤 필요하면 운영자 재발급.
- QR와 PC 코드는 같은 고객을 가리키지만 각각 독립 일회용. 두 기기의 금융 상태는 공유, 동시 거래 안전은 기존 검산/멱등성 유지. 한 종류 재발급/폐기 시 해당 종류로 발급한 기존 JWT도 무효. 행사 종료/전체 폐기/비활성 시 모두 차단. 브라우저 로그아웃은 기존처럼 쿠키 삭제이며 다시 접속하려면 운영자 재발급이 필요하다.
- 실제 AI 권한은 #197 별도. [운영 및 보안 계약](DEMO_INVITE_IMPLEMENTATION.md). 실제 DEV/FE 연동 및 Gateway/동일 영속 장부 확인 전 기본 OFF.

- #196 후속: 보호 API의 일시적 503은 로그인 만료(401)와 다르다. 기존 세션을 임의 삭제하거나 초대 교환을 자동 재시도하지 않고 운영자 확인/세션 재조회 안내. 동시 폴링 및 교환 부하의 실환경 확인 전 활성화하지 않는다.

## 12/09 · #205 운영 콘솔 및 웹 내부 알림 계약 (검토 후보)

- API-34 GET /push/config: 기존 enabled와 vapidPublicKey는 **OS Web Push** 상태 그대로. 새 boolean inAppEnabled가 true이면 키가 없어도 heartbeat를 시작한다. 앱 heartbeat 준비/기기 식별은 OS PushManager·Notification 권한·서비스 워커 등록과 분리(PC 동일 출처 휴대폰 프레임 포함, 일반/심사위원 REAL에서만). 실제 학생 /demo는 기존 실제 금융 API 차단 유지, 익명 방송은 BE #206 별도 계약.
- API-37 기존 5초 heartbeat/sequence/ACK 및 15초 active 기준 재사용. 알림 동의 OFF 고객도 접속 신호는 저장하며 notificationsEnabled=false/빈 알림. 기기 권한은 OS Push에만 필요. 급여 입금 및 신규 급여 배너는 수신 동의와 독립. 알림을 표시한 뒤에만 ACK. 공급자 수락은 실제 OS 표시 성공과 구분.
- 팀 운영자 전용 API는 공개 고객 Swagger와 분리. [ADMIN_CONSOLE_IMPLEMENTATION.md](ADMIN_CONSOLE_IMPLEMENTATION.md), [admin-openapi.yaml](admin-openapi.yaml). 별도 승인 HTTPS/운영자 자격, 프론트 메모리에서만 수동 입력·관리, 고객 JWT/쿠키·학생/QR 경로와 혼용 금지. 관리 API의 실제 UI 연동 및 Gateway 검증 전 공개 운영 경로 금지.
- GET /api/v1/internal/admin/users?size=30&cursor=user_N: registeredUsers/onlineUsers는 전체 DB 고객의 집계(관측 OFF이면 onlineUsers=null), users/nextCursor는 승인 owner/login이 일치하고 활성인 합성 계정의 상세만 제공. 비승인 고객은 개인별 ID/가명·접속/동의/기기 등록/설정/금액을 반환하지 않는다. CHECK_REQUIRED는 지급 가능 확정이 아니며 POST /payroll/preview에서 서버 전체 검산. PAID_RECORDED는 급여 원장/이벤트 기록이 확인된 상태. 폴링으로 notificationStatus 갱신. 조회 실패/미확인은 0 또는 미접속으로 단정하지 않음.
- POST /api/v1/internal/admin/payroll/preview: scope=ALL, userIds=[] 또는 SELECTED, userIds=[user_N,...]. 반환 candidates·eligibleCount·ticket(없으면 null). ALL은 전체 승인 대상이며 페이지 범위 아님. 확인창은 READY 대상/금액 및 제외 사유를 그대로 표시, 실제 confirm에는 ticket만 전송. POST /payroll/confirm 결과는 고객별 PAID/ALREADY_PAID/BLOCKED/UNKNOWN 및 notificationStatus; 응답 유실 시 상태 조회/미리보기 후 운영자 재확인, 같은 승인 ticket 유효기간에만 안전 재시도. 금액·날짜·계좌를 프론트에서 보내거나 계산하지 않는다.
- 운영자 UI는 승인된 합성 고객만 실제 지급 가능. #208의 P02 전용 PRE_CREDIT 모드로 새로 준비한 D194 독립 계정(12/07~10 승인 원천)은 owner별 급여 참조를 서버가 생성하여 #205 계약 그대로 지급한다. 기존 고정 P02/P03 원천 유지, 일반/기존 rolling 및 미준비 계정은 제외 또는 검산 차단. 새 배치와 실제 자료 승인/검증 전 모든 심사위원 지급 가능으로 표시 금지. 학생 Mock 전원 방송/초기화는 #206/#67 이후.


- 기본 OFF에서 앱 heartbeat/접속 관측은 중지되며 OS도 OFF이면 PushScheduler 작업을 등록하지 않는다. 발표용 앱 알림을 쓰려면 두 WAS에서 APP_PUSH_IN_APP_ENABLED=true를 명시 승인한다. 기존 OS Web Push를 ON으로 사용하는 환경에서도 기존 앱 활성/ACK 동작을 보존하려면 앱 스위치를 별도로 true로 설정·검증해야 한다. 고객 수신 동의는 이 서버 운영 스위치와 별개이고 기존 급여 입금·배너는 변경하지 않는다.
- 관리자 HTTP 429 `ADMIN_RATE_LIMIT`(인증된 단일 WAS 제한)과 Gateway 429(비JSON 가능)는 별도 처리. 관리자 401/403/503을 고객 JWT 만료로 처리하지 않는다. 폴링 중단/제한 안내 및 운영자 확인 후 재개, 지급 confirm 응답 유실/UNKNOWN은 상태 대조 전 자동 재전송 금지. 비승인 고객 집계는 표에 가상 가명 행으로 만들어 표시하지 않는다.

## 학생 DB 가입 후보 (#149 · 12/09 변경)
- 기존 /auth/signup 및 /auth/signup/availability를 사용하고 학생용 QR 진입에서는 X-Payday-Student: 1, X-Payday-Browser: 1을 전송한다. 같은 Origin의 HTTPS, Authorization/기존 세션 쿠키 없음. 별도 가입 화면의 전체 로그인 ID는 STU+영문 대문자·숫자 1~7자(최대 10자). 이름/비밀번호와 기존 중복 확인·LoginData/쿠키 형식 유지. 서버가 P01 고정 배정, 고객마다 독립 금융 원천. 일반 가입은 기존 랜덤이며 STU 예약. 기존 계정의 로그인은 그대로 유지. 403은 접속 경계/이미 로그인 상태 확인, 503은 미승인/미활성. 실패 시 일반 가입 또는 로컬 Mock으로 자동 우회하지 않는다.
- 실제 학생 가입은 기본 OFF. 고정 AI/후보의 서버 검산·저장·실모델 차단, 행사 승인된 학생 식별 및 관리자 조회/지급, QR/FE·부하 검증 전 공개하지 않는다. 기존 STU 이름이 있는지 별도 사전 점검, 접두사만으로 권한이나 관리자 상세 조회 승인 금지. 고정 AI 응답은 별도 서버 스위치가 ON인 학생 계정에서만 제공하는 후보가 추가되었다. 기존 분석·질문·후보·선택·적용·승인/모의 실행 API를 그대로 사용하고 프론트에서 금융값을 하드코딩하거나 모델 호출로 우회하지 않는다. 학생 화면에서는 시연용 고정 결과임을 표시한다. 상세 조건 및 미완료 검증은 [가입 구현 가이드](SIGNUP_IMPLEMENTATION.md) 참조.


## 학생 P01 월급 입금 전 시연 후보 (12/09)

- 별도 날짜별 P01 원천은 12/07~10 KST 06:00 기준. 기존 표준 P01과 달리 당일 급여 320만원, 급여 이후 성과급 10만원, 제외 지출 10만원을 아직 발생하지 않은 거래로 보류한다. 입금 전 잔액/출금 가능액 25만원, 이전 급여 3건, BANK-004 36건. 지급 후 잔액 345만원, 원천 37건, 선택 가능 원금 320만원(표준 기입금 P01의 310만원과 구분). 기존 고객과 기존 원천을 수정하지 않는다.
- `node scripts/prepare_demo_precredit_catalog.mjs 2026-12-09 NEW_DIRECTORY --student-p01`로 검토 catalog 및 digest 생성. 자동 승인 금지. 격리 검증·팀 승인된 정확한 파일/해시만 읽는다. APP_SIGNUP_STUDENT_PRE_CREDIT_ENABLED=false 기본 OFF; ON 시 APP_SIGNUP_STUDENT_PRE_CREDIT_FILE/DIGEST/DATE가 동일 당일 승인 자료여야 한다. 잘못되거나 누락되면 학생 가입 503, 표준 P01/rolling으로 우회하지 않는다. 일반 가입 설정/랜덤은 보존. 기존 가입 접근/정원/동시성 제한 필수.
- 학생별 원천 복제 트랜잭션 안에서 입금 전 잔액·이전 급여·당일 거래 없음·원천 증빙·초기 설정을 재검증, 불일치 롤백. 기존 기관 지급 API에 학생 원천을 노출하지 않는다.
- APP_ADMIN_STUDENT_TARGETS_ENABLED=false 기본 OFF. 승인된 행사 시간에 생성된 활성 STU, 소유 P01 원천 및 해당 날짜의 입금 전 합성 약정 증빙만 관리자 지급 승인 후보에 추가(읽기 상세와 별개). 고정 승인 계정과 함께 ALL 승인 후보 50명 초과 시 409 ADMIN_BATCH_LIMIT(부분 확인권 없음). SELECTED/confirm은 요청 대상별 승인 및 최대 50명 검증. 행사별 영구 등록 식별·더 큰 배치 정책은 별도. 활성 소유 모의 원천/BANK-001이 검증된 일반/학생 고객도 읽기 전용 상세 표시, 미검증 고객은 집계만 유지.
- 기존 고객별 검산·설정 완료·정확한 급여일/회사/계좌·동의 및 원장 멱등 지급 경로 유지. 학생은 최초 설정에서 P01 급여일을 해당 시연일로 지정해야 한다. 실제 CI/DEV, FE, 동시 지급·부하, 가입/자료/운영 승인 및 공개 QR 검증 전 ON 금지.

### #196 심사위원 PWA 재진입

API-39 `GET /api/v1/auth/session`의 `data.demoInvite`는 서명·계정·초대 장부 검증을 통과한 초대 세션이면 true, 일반 로그인/가입 세션이면 false이다. FE는 심사위원 화면을 복원할 때 true만 인정하며 기존 일반 고객 쿠키를 임의로 교환하지 않는다. 기존 userId 계약은 유지한다. 이 값은 UI 분기용이며 금융/AI 접근 권한은 기존 서버 정책이 별도로 강제한다.

초대 교환 응답의 HttpOnly/Secure/SameSite=Strict 쿠키에만 `Max-Age=expiresIn`을 부여한다(최대 3600초 및 행사 잔여 시간). 브라우저/PWA 저장소가 분리되는 실제 기기는 재발급 절차를 검증한다. 일반 로그인/가입은 기존 세션 쿠키 그대로 유지한다.

- #210 /users: 첫 페이지의 judgeEvent와 각 행 judge는 선택/nullable 필드. 현재 활성 행사 및 서버 발급 증빙이 확인된 계정만 심사위원 전용 집계(#285)로 분류. 고정 승인 JUDGE는 judge=null, 기존 서버 미지원/행사 OFF는 미확인. #283의 전체 목록 순회 및 STUDENT/MEMBER role 유지. #249 학생 헤더/쿠키 계약 유지. 전체 지급 409 ADMIN_BATCH_LIMIT 시 부분 확인권 없이 선택 50명 이하로 안내(재인증 대상 아님). 정적 계약 대조 완료, 실제 FE/DEV·4기기·300명 부하 검증 및 팀 승인 별도.

- #217 기기별 자격 4시간/선택 행사 기간: 관리자 judgeEvent·judge는 양쪽 유한 시작·종료가 설정된 현재 승인 행사에 한정. 기간 미설정/1970~9999 열린 경계/기간 외/비활성은 null(현황 미확인)이며 QR 접속 자체 및 고정 승인 역할과 별개. #285 기존 optional/nullable 파서 및 미확인 표시 계약 유지. 발표 운영 시 실제 행사 시작·종료를 명시 설정해야 현황 집계가 가능하다.
