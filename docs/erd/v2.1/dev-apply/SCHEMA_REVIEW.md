# #70 ERD·DB 산출물 대조 (2026-12-07)

대상: develop e274b9b의 모델/참고 DDL/JPA 매핑/ERD 및 팀 DB 설계·DB 명세 산출물. 실제 DEV 스키마 미확인. 스프레드시트는 점검만 수행.

| 항목 | 현재 기준 | 기존 문서 차이 |
| --- | --- | --- |
| 테이블/컬럼 | 39/641 | 산출물 39/640, 기존 운영 문서 41/660 |
| FK | 110 단일 + 12 복합 | 설계 관계 목록 122행, 컬럼 추가로 FK 변경 없음 |
| CHECK/UNIQUE | 논리 CHECK 224, UNIQUE 49 | 과거 234/50 등은 이전 모델; CHECK 객체 수와 구분 |
| 인덱스 | 명시적 13(일반 11, 부분 UNIQUE 2) | 과거 15/부분 4는 이전 모델 |

640개 시트 컬럼을 모델 키(테이블ID에서 T_ 제거 및 소문자화, 컬럼ID)로 대조: 누락 1, 추가 0, 타입/NULL 불일치 0, 단일 FK 참조 불일치 0. 기존 4개 설명 문자열 차이는 상세 표현이며 planned_cashflow.direction은 확인된 예정 유입(조회·캘린더 전용)으로 표현을 정합화할 필요가 있다. 기존 입금액/선택 원금 설명은 의미 일치.

시트 정정 항목:

- DB 설계 B3/B4: 날짜/SHA/39·641 및 #114 머지·실제 DEV 미확인 상태. 관계 목록 변경 불필요(개수 대조).
- DB 명세 B3: 같은 기준. allocation_plan.applied_source_as_of 행 추가: TIMESTAMPTZ, NULL Y, DEFAULT 없음, PK/FK 없음, 금융 원천 기준시각(applied_at과 구분, 기존 미확인 NULL). 기존 T_ 표기/번호/서식 보존.
- DB 명세 N529/N533/N534의 구 CHECK를 모델의 정확한 신규 CHECK로 교체: CHECK (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (scheduled_date IS NOT NULL AND (execution_timing IN ('WAIT','NOW') OR (execution_timing = 'KEEP' AND purpose IN ('REQUIRED_PAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') AND planned_cashflow_id IS NOT NULL))))
- planned_cashflow.direction(485행)에서 IN은 확인된 예정 유입, 월급 외 유입은 조회·캘린더 전용. 실제 배분 가용액으로 간주 금지. 정확한 문구는 모델 참조.
- 원본 스프레드시트 수정은 담당자 승인 범위로 분리. GitHub에 내부 공유 링크/접속값 기록 금지.

#114로 실제 구조 변경 완료, #70 PR은 문서/읽기 전용 운영 SQL만 포함한다. Entity, DTO/API, 모델·참고 DDL 및 금융 수치 변경 없음. [운영 가이드](README.md).
