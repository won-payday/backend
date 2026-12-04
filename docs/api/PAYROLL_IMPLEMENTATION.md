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

API-07은 급여일 1~31을 저장하며 API-12는 등록일이 없는 달에 말일로 입금일을 대조한다. 다음 급여일을 계산하는 시연 분석에는 `CALENDAR_DAY`를 명시한다. 영업일 이동은 원천 근거와 연동이 준비될 때까지 보류한다. `notifications=false`여도 설정 완료와 급여 매칭이 가능하다. 알림 동의와 독립된 미적용 급여 배너는 API-24의 목표 계약이다.
