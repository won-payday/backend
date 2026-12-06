# 급여 입금 식별과 배분 가능액 (#54)

## API-12: 모의 은행이 보내는 입금 이벤트

- 물리 입금 거래는 모의 기관 조회 원천에 이미 있어야 한다. API-12는 입금이나 잔액을 만들지 않는다. 현재 유효한 조회, 본인 급여계좌, 확정된 SALARY 입금, 회사 매칭 토큰, 원본 금액·시각 및 KST 급여일을 대조한다. 날짜만 알려진 원천에는 이벤트 시각을 덮어쓰지 않는다. 취소·정정 연결, 불명확한 후보, 원천 불일치, 증명되지 않은 휴일 이동은 `UNCONFIRMED`로 보류한다. 월말에 등록한 날짜가 없으면 말일을 사용한다.
- 기존 Bearer 형식에서 모의 기관 전용 자격 증명만 허용한다. DEV에는 인프라 승인 후 `APP_PAYDAY_MOCK_PAYROLL_TOKEN`에 별도 32바이트 난수를 Base64URL(패딩 없음)로 인코딩한 값을 런타임으로 주입한다. 미설정이면 접근할 수 없다. 고객 JWT는 이 경로에서 거절되며 기관 토큰은 고객 API에서 사용할 수 없다. 브라우저에서는 호출하지 않는다.
- 성과급·출장비·일반 송금은 `IGNORED`다. 같은 이벤트 ID와 동일 본문은 최초 결과를 돌려주고, 다르면 `409 EVENT_CONFLICT`다. 같은 시각의 다른 ISO 오프셋 표기는 동일하다. 보류 판정을 재평가해야 하는 경우 기관이 새 증빙과 새 이벤트 ID를 제출한다.
- 모의 기관 검증을 일시적으로 사용할 수 없으면 `503 PAYDAY_TEMPORARILY_UNAVAILABLE`을 반환한다. 이때는 최초 판정이나 알림을 저장하지 않으므로, 복구 후 같은 이벤트 ID와 본문으로 재시도한다.
- 알림을 허용한 고객의 급여만 `payday_notification`에 거래당 최대 한 건 `PENDING`으로 남긴다. 접수 응답의 `notificationSent`는 `false`다. 전달 방식과 프론트 알림 진입 경로는 별도 팀 합의가 필요하다.

## API-13과 #21 원금 검증

- `GET /api/v1/salaries/{salaryId}`는 JWT 소유 거래의 입금일·원본 시각·입금액을 반환한다. 실제 시각 미확인은 `creditedAt: null`이다. 급여 참조는 모의 원천의 거래 참조이며 타 고객, 다른 거래 종류, 취소·정정 거래는 404로 처리한다.
- 12/03 선택 원금 정책: 검증 급여액·최신 잔액·출금 가능액의 최솟값(0 이상). 기존 목적성 확보금 차감 없음. 미확인 UNCONFIRMED/null, 확인 0원 UNAVAILABLE, 기적용 ALREADY_PLANNED/existingPlanId.
- #21의 세션 생성 트랜잭션에서 `SalaryPrincipalService.requirePrincipal(owner, salaryId, selectedKrw)`를 호출한다. 같은 고객 잠금에서 거래·최신 가용액·기적용 계획을 검증한다. 반환값의 `depositTxnId`를 세션 키로 사용하고, `unallocatedKrw`는 급여통장에 남기고 배분 계산에서 제외한다. #22의 영구 계획 응답은 `AllocationPlanReference.of(plan)`을 공유한다. 같은 급여 최종 적용 후 재분석/재적용 금지(동일 요청 재전송만 재사용).

## 데이터 적용

`payroll_event_receipt` 한 테이블과 컬럼 6개가 추가된다. Seed와 독립 금융 기대값은 유지된다. [DB 변경 SQL](../erd/changes/20261202_payroll_event_receipt.sql)은 승인된 DEV 경로에서만 적용한다. 반복 시연에는 새로운 이벤트 ID를 사용한다.

API-07 신규 저장은 PREVIOUS_BUSINESS_DAY 고정, 생략 시 같은 값, 다른 규칙/명시 null은 400. API-12 및 API-15는 공통 PayrollCalendar를 사용한다. 기존 CALENDAR_DAY 행은 과거 검산 호환용. `notifications=false`여도 설정 완료와 급여 매칭이 가능하다. API-24/25는 #23 구현 대기.

## 12/04 급여일 코드 전환 (DEV 미검증)

[12/04 확정 계약 및 현재 연동 기준](DECISIONS.md#1204-확정-계약) 참조. #93에서 급여일 계산 공통 로직 추가; 머지·DEV 배포 및 독립 검산은 별도.
API-12/15/25 공통 서버 날짜 규칙. 실제 입금 우선, 휴일 원천 미확보 시 확정 금지. 과거 검산 보존.

### 휴일 원천 및 운영 범위

- `PayrollCalendar`는 급여 예정일에 한해 2026~2027년 대한민국 공휴일·대체공휴일과 토·일요일을 사용합니다. 2026/2027 공식 월력요항 및 2026년 노동절·제헌절 공휴일 추가를 반영했습니다.
- 출처: [2026년 월력요항 발표](https://www.kasa.go.kr/prog/plcyBrf/brief/kor/sub01_01_04/view.do?plcyBrfNo=202), [2027년 월력요항 발표](https://m.korea.kr/briefing/pressReleaseView.do?newsId=156768474), [인사혁신처 2026년 노동절·제헌절 공휴일 지정](https://www.mpm.go.kr/mpm/comm/newsPress/newsPressRelease/?cntId=4250&mode=view), [공휴일 상세 날짜 2027](https://astro.kasi.re.kr/kor/life/post/calendarData?search_year=2027). 확인 기준 2026-12-04.
- 지원 연도 밖 또는 연도 경계에서 검증 범위를 벗어나면 예정일 미확인으로 처리합니다. 새 임시공휴일·연도 추가는 공적 근거 확인 후 달력 데이터 및 경계 테스트를 갱신해야 합니다. 외부 API 키·네트워크 호출·추가 DB 테이블은 필요하지 않습니다.
- 실제 입금 거래의 원본 날짜는 수정하지 않습니다. API-12는 기존 원천/회사/계좌/금액/시각 검증과 함께 보정된 지급 예상일 또는 확인된 명목 지정일을 대조하며 그 외 불일치는 UNCONFIRMED입니다. 이전 달로 앞당겨진 회차는 다음 명목 월을 구분합니다. API-25는 #23에서 `PayrollCalendar.expectedPayday` 재사용 및 실제 거래 중복 제거.
- P01~P05 기존 CALENDAR_DAY 독립 기대값은 수정하지 않았습니다. 별도 새 정책 회귀 테스트는 동일한 원천의 예정 출금(최종 12/21)과 12/24 경계 및 금액 불변성을 대조합니다. 실제 새 독립 검산 및 DEV는 별도.

## #123 회사 토큰과 최초 설정 추천

API-05 추천, API-07 고객 확인값 저장, API-12 기관 급여처 매칭은 로그인 ID에 의존하지 않는 동일 회사명 정규화 SHA-256을 사용한다. 신규 합성 초기 원천은 급여처 표시명 및 설정·급여 거래 토큰을 함께 정합화한다. 기존 일반 회사 해시 결과는 유지한다. 과거 `MOCK_EMPLOYER_*` 특례 토큰을 담은 사용 이력 DB는 자동 변환하지 않는다. 최신 초기 archive와 호환 배포본을 #70에서 검증·승인하고, 기존 이력 DB는 별도 보존/복구 경로에서 검토한다. 급여 입금 이벤트를 생성하는 모의 기관은 표시명(예: `모의회사 P01`)을 payerLabel로 보내야 한다. 금융 금액·거래 날짜 및 승인/실행 규칙 불변.
