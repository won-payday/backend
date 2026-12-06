# #70 ERD·DB 산출물 대조 (2026-12-07)

대상: develop e274b9b의 모델/참고 DDL/JPA 매핑/ERD 및 팀 DB 설계·DB 명세 산출물. 실제 DEV 스키마 미확인. 담당자 요청에 따라 두 산출물의 원본을 정정하고 재대조 완료.

| 항목 | 현재 기준 | 기존 문서 차이 |
| --- | --- | --- |
| 테이블/컬럼 | 39/641 | 산출물 39/640, 기존 운영 문서 41/660 |
| FK | 110 단일 + 12 복합 | 설계 관계 목록 122행, 컬럼 추가로 FK 변경 없음 |
| CHECK/UNIQUE | 논리 CHECK 224, UNIQUE 49 | 과거 234/50 등은 이전 모델; CHECK 객체 수와 구분 |
| 인덱스 | 명시적 13(일반 11, 부분 UNIQUE 2) | 과거 15/부분 4는 이전 모델 |

640개 시트 컬럼을 모델 키(테이블ID에서 T_ 제거 및 소문자화, 컬럼ID)로 대조: 누락 1, 추가 0, 타입/NULL 불일치 0, 단일 FK 참조 불일치 0. 기존 4개 설명 문자열 차이는 상세 표현이며 planned_cashflow.direction은 확인된 예정 유입(조회·캘린더 전용)으로 표현을 정합화할 필요가 있다. 기존 입금액/선택 원금 설명은 의미 일치.

시트 정정 완료 항목:

- DB 설계 B3/B4 및 B8/C8/F7 링크: 날짜/SHA/39·641 및 #114 머지·실제 DEV 미확인 상태. 관계 목록 변경 불필요(개수 대조).
- DB 명세 B3/B4: 같은 기준 및 데이터 사전 링크 갱신. allocation_plan.applied_source_as_of 520행(번호 513) 추가: TIMESTAMPTZ, NULL Y, DEFAULT 없음, PK/FK 없음, 금융 원천 기준시각(applied_at과 구분, 기존 미확인 NULL). 기존 T_ 표기/번호/서식 보존.
- DB 명세 기존 N529/N533/N534(행 추가 후 N530/N534/N535)의 구 CHECK를 모델의 정확한 신규 CHECK로 교체: CHECK (purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (scheduled_date IS NOT NULL AND (execution_timing IN ('WAIT','NOW') OR (execution_timing = 'KEEP' AND purpose IN ('REQUIRED_PAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') AND planned_cashflow_id IS NOT NULL))))
- planned_cashflow.direction(485행)에서 IN은 확인된 예정 유입, 월급 외 유입은 조회·캘린더 전용. 실제 배분 가용액으로 간주 금지. F485/M485 수정. 기존 확보금 funding 참조가 남았던 reserved_amount의 컬럼명(추가 후 F532)도 현행 의미로 정정.
- 재대조: 39개 테이블, 641개 고유 컬럼, 관계 목록 122행. 컬럼 키/타입/NULL/기본값/PK·FK/참조 대상/제약·명시적 인덱스 누락·불일치 0건. 번호 1~641 연속, 신규 행 서식 및 PK/FK·NULL 드롭다운이 인접 행과 일치하고 기존 고정 영역 유지. 관계 목록은 개수만 확인했다. 브라우저 화면 렌더 검증은 미수행; API 메타데이터 확인. GitHub에 내부 공유 링크/접속값 기록 금지.

#114로 실제 구조 변경 완료, #70 PR은 문서/읽기 전용 운영 SQL만 포함한다. Entity, DTO/API, 모델·참고 DDL 및 금융 수치 변경 없음. [운영 가이드](README.md).
