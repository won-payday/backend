# API 명세 초안 (v0)

> WBS 3.5 API 명세 작성 · 작성일 2026-11-24 · 기준: 서비스 이용 흐름(P01~P18)
>
> **초안입니다.** 엔드포인트 목록과 공통 규칙을 먼저 확정하고, 요청·응답 필드는 ERD·UI 메뉴 구조가 확정되면 채웁니다.
> 구현이 시작되면 실제 명세는 Swagger(`/swagger-ui.html`)가 기준이 되고, 이 문서는 목록과 결정 사항만 관리합니다.

---

## 1. 공통 규칙

| 항목 | 규칙 |
|---|---|
| 기본 경로 | `/api/v1` |
| 형식 | JSON, 필드명 camelCase, UTF-8 |
| 인증 | `Authorization: Bearer {accessToken}` (로그인·Swagger·헬스 체크 제외 전부 필요) |
| 금액 | 정수(원 단위). 예: `3200000` |
| 날짜 | `yyyy-MM-dd` (예: `2027-03-15`), 연월은 `yyyy-MM` (예: `2027-03`) |
| 일시 | ISO-8601, 한국 시간 오프셋 포함 (예: `2026-11-24T17:00:00+09:00`) |
| 비율 | 소수 (예: 연 3.5% → `0.035`) |
| 목록 조회 | 쿼리 `page`(0부터), `size`(기본 20) / 응답 `data`에 `content`, `page`, `size`, `totalElements` |
| ID | 숫자(Long) |

### 공통 응답

성공
```json
{ "success": true, "data": { }, "error": null }
```

실패
```json
{ "success": false, "data": null, "error": { "code": "COMMON_400", "message": "요청 값이 올바르지 않습니다." } }
```

### 에러 코드

| code | HTTP | 뜻 |
|---|---|---|
| `COMMON_400` | 400 | 요청 값 오류 (검증 실패 시 message에 필드명 포함) |
| `COMMON_401` | 401 | 로그인 필요 / 토큰 만료 |
| `COMMON_403` | 403 | 권한 없음 (다른 고객 데이터 접근 등) |
| `COMMON_404` | 404 | 대상 없음 |
| `COMMON_500` | 500 | 서버 오류 |
| `MYDATA_*` | 4xx | 마이데이터 동의 범위 밖, 동기화 실패 등 (구현 시 추가) |
| `ANALYSIS_*` | 4xx | 분석에 필요한 정보 부족(초기 설정 미완료 등) (구현 시 추가) |

도메인 에러 코드는 `ErrorCode` enum에 `도메인_` 접두어로 추가합니다.

---

## 2. 엔드포인트 목록

`상태`: 초안 = 경로만 확정 / 필드 미정

### 인증·고객 (P01·P02)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/auth/login` | 데모 로그인. 우리WON뱅킹 연동 대신 페르소나 ID로 로그인하고 토큰 발급 | P01 |
| GET | `/members/me` | 내 정보 + 초기 설정 상태(동의 완료, 추가 정보 등록 완료) → 대시보드/정보 등록 화면 분기 | P01·P02 |

### 마이데이터 (P02·P03·P07)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/mydata/consents` | 동의·전송요구 범위 조회 (기관, 정보 종류, 동의일, 유효기간) | P02 |
| POST | `/mydata/sync` | 마이데이터 불러오기·갱신. 마지막 동기화 이후 데이터만 가져오고 분류까지 수행 | P03·P07 |
| GET | `/mydata/sync-status` | 마지막 동기화 시각, 갱신 필요 여부 | P07 |

### 거래내역·분류 (P03)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/transactions` | 거래내역 목록 (`from`, `to`, `category`, `type` 필터) | P03 |
| GET | `/transactions/summary` | 월별 수입·고정지출·변동지출 합계와 카테고리별 합계 (`month`) | P03 |
| PATCH | `/transactions/{transactionId}/category` | (선택) 고객이 카테고리 수정 → 같은 가맹점에 사용자 규칙 적용 | P03 |

### 자산·부채 (P03·P04·P06-3)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/assets` | 마이데이터 자산·부채 + 직접 입력한 자산·부채 목록 | P03 |
| POST | `/assets/manual` | 미연결 자산·부채 등록 | P04·P06-3 |
| PATCH | `/assets/manual/{assetId}` | 미연결 자산·부채 수정 | P06-3 |
| DELETE | `/assets/manual/{assetId}` | 미연결 자산·부채 삭제 | P06-3 |

### 추가 정보 (P04·P06-3)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/profile` | 투자 성향, 은퇴 예정 시점 | P04 |
| PUT | `/profile` | 투자 성향, 은퇴 예정 시점 저장 (미입력 시 초기값 사용) | P04·P06-3 |
| GET | `/profile/income-changes` | 미래 소득 변화 목록 | P04 |
| POST | `/profile/income-changes` | 소득 변화 등록 (시점, 변동 금액) | P04·P06-3 |
| PATCH | `/profile/income-changes/{incomeChangeId}` | 소득 변화 수정 | P06-3 |
| DELETE | `/profile/income-changes/{incomeChangeId}` | 소득 변화 삭제 | P06-3 |

### 재무 목표 (P04·P06-1)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/goals` | 목표 목록 (단기·장기·생활비) | P04·P06-1 |
| POST | `/goals` | 목표 등록 (종류, 금액, 목표 시점, 반복 주기, 우선순위) | P04·P06-1 |
| PATCH | `/goals/{goalId}` | 목표 수정 | P06-1 |
| DELETE | `/goals/{goalId}` | 목표 삭제 | P06-1 |

### 긴급 지출 (P06-2)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/expense-events` | 긴급 지출 입력 (금액, 날짜, 목적) → 검증 결과와 중복 의심 여부를 담아 `PENDING`으로 저장 | P06-2 |
| POST | `/expense-events/{expenseEventId}/confirm` | 고객 확정 → `CONFIRMED` | P06-2 |
| GET | `/expense-events` | 긴급 지출 목록 | P06-2 |
| DELETE | `/expense-events/{expenseEventId}` | 확정 전 취소 | P06-2 |

확정 후 분석은 `POST /analyses`에 `expenseEventId`를 넣어 실행합니다(현금화 가능 여부 = 분석과 같은 계산).

### 대시보드 (P05·P18)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/dashboard` | 자산·부채·가용 현금 요약, 목표, 현재 계획, 최근 분석 요약, 데이터 기준 시각 | P05·P18 |

### 분석 (P08·P09·P17)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/analysis-conditions` | 저장된 분석 조건 (최소 유지자금, 활용 가능 자산 범위, 분석 기간 등) | P08 |
| PUT | `/analysis-conditions` | 분석 조건 저장 | P08 |
| POST | `/analyses` | 분석 실행 → 새 분석 버전 생성 | P09·P17 |
| GET | `/analyses/{analysisId}` | 분석 결과: 월별 예상 잔액, 부족 시점·금액·원인, 목표별 달성 가능성, 보유자산 활용 가능성, 설명 문장 | P09 |
| GET | `/analyses` | 분석 이력(버전) 목록 | P17·P18 |

### 대안 (P10·P11)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/analyses/{analysisId}/alternatives` | 대안 생성 (규칙 기반 계산 + AI 도구 호출, 결과 재검증) | P10 |
| GET | `/analyses/{analysisId}/alternatives` | 현상 유지 + 대안 비교표 (확보 금액, 소요 기간, 비용, 위험, 목표 달성 여부) | P11 |

### 계획 (P12·P13)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/plans` | 대안 선택 후 계획 저장 (`alternativeId`, 고객이 조정한 값) | P12·P13 |
| GET | `/plans/current` | 현재 적용 중인 계획 | P13·P18 |
| GET | `/plans` | 계획 이력 | P17 |

조건을 수정해 다시 보고 싶으면(P12 → P08) 조건 저장 후 `POST /analyses`를 다시 호출합니다.

### 상품 연결 (P14)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| GET | `/products/{productId}` | 상품 조건·비용·위험·유의사항 | P14 |
| GET | `/products/{productId}/link` | 가입·거래 화면 이동 정보. 실제 거래는 실행하지 않음 | P14 |

### 보고서 (P15)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/reports` | 보고서 데이터 생성 (`analysisId`, `planId`) | P15 |
| GET | `/reports/{reportId}` | 보고서 화면 데이터. PDF는 프론트 화면 + 브라우저 인쇄로 저장(서버 보관 없음) | P15 |

### PB 상담 (P16)

| 메서드 | 경로 | 설명 | 흐름 |
|---|---|---|---|
| POST | `/consultations` | 상담 신청 (주제, 희망 일시, 메모, 보고서 공유 동의 여부, `reportId`) | P16 |
| GET | `/consultations` | 내 상담 신청 목록 | P16 |

보고서는 `shareReport=true`이고 `reportId`가 있을 때만 PB에게 전달합니다.

---

## 3. 핵심 API 예시 (초안)

필드는 ERD 확정 후 바뀔 수 있습니다. 숫자는 형식 예시이며 계산 기대값이 아닙니다.

### POST `/auth/login`

요청
```json
{ "personaId": "P001" }
```
응답 `data`
```json
{ "accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 3600 }
```

### POST `/mydata/sync`

요청: 본문 없음 (마지막 동기화 이후만 가져옴)

응답 `data`
```json
{
  "syncedAt": "2026-11-24T17:00:00+09:00",
  "accountCount": 4,
  "transactionCount": 312,
  "unclassifiedCount": 3
}
```

### POST `/analyses`

요청
```json
{ "expenseEventId": null }
```
조건은 저장된 분석 조건을 사용합니다. 긴급 지출 분석이면 `expenseEventId`를 넣습니다.

응답 `data`
```json
{ "analysisId": 12, "version": 3, "dataSyncedAt": "2026-11-24T17:00:00+09:00" }
```

### GET `/analyses/{analysisId}`

응답 `data`
```json
{
  "analysisId": 12,
  "version": 3,
  "analyzedAt": "2026-11-24T17:01:00+09:00",
  "dataSyncedAt": "2026-11-24T17:00:00+09:00",
  "monthlyBalances": [
    { "month": "2026-12", "expectedBalance": 5200000 },
    { "month": "2027-01", "expectedBalance": 4100000 }
  ],
  "shortfalls": [
    { "month": "2027-03", "amount": 3200000, "reason": "GOAL", "goalId": 5 }
  ],
  "goalResults": [
    { "goalId": 5, "achievable": false, "gapAmount": 3200000 }
  ],
  "explanation": "2027년 3월 결혼 자금 목표 시점에 약 320만 원이 부족합니다."
}
```
`explanation`만 AI가 만들고, 나머지 숫자는 모두 규칙 기반 계산 결과입니다.

### GET `/analyses/{analysisId}/alternatives`

응답 `data`
```json
{
  "baseline": { "label": "현상 유지", "shortfallAmount": 3200000 },
  "alternatives": [
    {
      "alternativeId": 31,
      "type": "ADJUST_GOAL",
      "title": "목표 시점 4개월 연기",
      "securedAmount": 3200000,
      "cost": 0,
      "riskLevel": "LOW",
      "goalAchievable": true,
      "productId": null,
      "reason": "월 저축액을 유지하면 2027년 7월에 목표 금액에 도달합니다."
    }
  ]
}
```
`type` 후보: `ADJUST_GOAL`(목표 조정), `ADJUST_SPENDING`(지출 조정), `CASH_OUT`(예금 해지·투자상품 매도), `LOAN`(모의 대출), `IMPROVE_ASSET`(자산관리 개선)

### POST `/plans`

요청
```json
{ "analysisId": 12, "alternativeId": 31 }
```
응답 `data`
```json
{ "planId": 7, "createdAt": "2026-11-24T17:05:00+09:00" }
```

---

## 4. 정해야 할 것

| 항목 | 현재 안 | 확인할 사람 |
|---|---|---|
| 로그인 방식 | 데모용 페르소나 선택 로그인 + JWT | 채원, 낙준 |
| 거래 카테고리 수정 API | 선택 기능으로 둠 (분류 확정은 백엔드 로직) | 채원, 은비 |
| 분석 실행 방식 | 동기 응답 (오래 걸리면 비동기 + 상태 조회로 변경) | 채원, 은비 |
| 금융 캘린더 | 요구사항상 선택 기능 → 목록에서 제외 | 팀 |
| 상품 데이터 | 모의 상품 목록(정적 데이터) | 은비 |
| 필드 확정 | ERD·UI 메뉴 구조 확정 후 | 은비, 낙준 |
