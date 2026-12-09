# #67 관리자 고객 초기화 — 별도 운영 스키마 검토안 (미승인)

사용자 12/09 결정: 일반 발표 공지는 제외, 학생/심사위원/발표자/예비/일반 가입 모두 개인·선택·전체 고객 단위 복원. 전체 DB 삭제/공유 상품 변경이 아니다. 기존 user id, login id, name, email, password_hash, created_at을 그대로 둔다.

## 설계 (승인 전 후보)
- 신규 **별도** `payday_reset` 스키마 2개 테이블. public 업무 42테이블/666컬럼과 JPA 자동 DDL을 변경하지 않는다. 운영 스키마 예외 설계·권한 승인 필요. `docs/erd/changes/20261209_admin_reset_review.sql`만 수동 적용 후보로 등록하고 자동 실행하지 않는다.
- baseline(owner_id PK, login_id, user_created_at, business_date, catalog_version, schema_hash, snapshot JSONB, generation, captured_at): 기존 계정 ID 및 생성 시각에 바인딩된 최초 고객 금융 그래프. 검증된 신규 복제 트랜잭션에서만 자동 캡처한다. 기존 고객은 동일 owner/login/created_at의 **검증된 최초 archive**에서 격리 복원·대조하여 DBA가 가져온 자료만 등록한다. 현재 변경된 운영 데이터를 최초 상태로 채택하는 HTTP API 없음.
- journal(operation_id UUID, owner_id FK baseline, previous_generation, business_date, baseline_hash, before_state JSONB, restored_at): 초기화 직전 고객 금융·동의·승인/실행·급여 영수증·푸시 상태의 감사/복구 자료. 복원과 같은 트랜잭션에서 적재. 같은 고객/세대 중복 금지. 사용자 암호 해시/계정 PII 행은 snapshot에서 제외. 밀봉 푸시 값 및 합성 금융 기록이 있으므로 비공개 보관, 로그/REST 공개 금지, 백업·보존기간·접근권한 별도 승인. DB 전체 백업과 복구 검증은 별도 필수.
- 35개 소유 그래프를 FK 순서에 따라 복원, 관계 교차·receipt 소유권·DB schema hash·날짜·동시 DML·미확정 분석/실행/푸시·row count·복원 후 원본 JSON 일치 검증. 미확인 또는 장애 시 전체 배치 rollback. 같은 고객의 원본 지급 전/후 상태를 복원하며 서로 다른 시나리오를 동일값으로 덮지 않는다.
- 실제 실행은 유지보수 전용: 모든 기존 WAS, 요청·AI/실행/푸시 worker 및 기관 호출을 차단/종료·drain, 전체 DB 백업 및 격리 복구 검증, 동일 신규 maintenance WAS만 시작 후 활성화. 운영 중 무중단 초기화로 홍보하지 않는다. 신규 초기화 승인 전 공용 DB 변경 없음. 날짜 불일치/기준선 없음/비활성 고객/미확정 작업은 차단. 전체는 등록 고객 전부의 허용 여부를 확인하며 일부만 처리하지 않는다.
- 세대가 바뀌면 고객 JWT credential tag를 무효화하도록 별도 registry 활성 설정을 모든 WAS에 유지한다. 같은 비밀번호로 다시 로그인 가능. registry를 초기화 사용 후 끄면 과거 JWT가 부활할 수 있으므로 금지. 신규 기준선/스키마·백업·권한·동시성 검증 전 전부 OFF.

## 준비 및 검증
1. 실제 DB 대상·합성 데이터 전용 확인, 현재 DB 백업/격리 복원 및 schema fingerprint 대조. DDL을 **격리 DB에서만** 시험. public 업무 ERD 및 JPA 매핑 변경 없음. 별도 schema 운영 계약은 팀 승인 필요.
2. 기존 고객의 최초 원천은 정확한 archive/가입 pack 및 ID 대응이 입증된 경우만 등록. 격리 원본에서 `payday_reset.capture_initial(owner,date,catalog_version)`을 호출해 생성한 baseline 행을 승인된 보안 경로로 옮겨야 한다. 원본/현재 고객 식별 및 공유 FK 대응 불일치 시 등록 금지. 실제 고객 기준선은 아직 준비되지 않음.
3. 리뷰·격리 PG 전체/선택/개인·롤백·중복·타 고객 불변·JWT 재인증·두 WAS 및 복구 검증. SQL/설정/운영 절차 승인 후 적용한다. 현재 후보는 실제 DEV 적용하지 않음.

### 12/09 후속 격리 검증

기존 rolling 금융/초대/지급 테스트는 합성 고객을 실제 커밋하는 경로도 있으므로 초기화 검증을 별도 CI PostgreSQL 서비스(`admin-reset-postgres`)로 분리한다. 기존 5명 Seed와 신규 P01/P02 두 명의 총 7명 개인/선택/전체 복원, 기존 5명 활성화·기준선 등록은 오직 격리 CI 트랜잭션에서 수행 후 롤백. 기존 해시/공유 상품/고객별 원본 보존 및 저널 증빙을 검증한다. 실제 DEV 기준선 승인·등록이나 초기화 수행이 아님. 기존 모의 카드 원천 `MOCK_WOORI_CARD`는 WOORICARD endpoint/기관 일치 조건으로 허용한다.

### 기존 고정 P01~P05 최초 기준선 등록 경로

- 기존 승인된 5개 계정 활성화 명령 `scripts/activate_demo_accounts.py`에 선택적인 `--capture-reset-baseline` 옵션을 추가. #70의 정확한 대상·초기 Seed·날짜·스키마·잠금 검증과 계정 활성화에 이어, 실제 활성화된 PAYDAY/PAYDAY02~05의 기준선을 **같은 트랜잭션**에서 5개 등록한다. 기준선 등록 실패 시 활성화도 롤백. 기본 옵션 미사용 시 종전 동작 유지. DEV는 날짜 및 variant를 명시 확인한 뒤에만 사용 가능. 초기화 운영 스키마가 이미 별도 승인·검증·적용된 경우에 한한다.
- 확인값 `PAYDAY_DEMO_RESET_BASELINE_CONFIRM=<YYYY-MM-DD>:standard` 또는 `<YYYY-MM-DD>:pre-credit-p02` 등 승인된 정확한 자료 variant. 기존 #70의 전체 백업/복원/스키마 검증 및 나머지 필수 확인값과 승인 조건은 그대로. #70 초기 archive 복원 직후의 초기 비활성 Seed에만 허용되며 이미 활성화되거나 사용한 기존 고객에 대한 임의 재등록은 거절한다. 실제 5인 활성화/기준선 등록은 아직 실행하지 않았다.
- 기존 단일 계정 활성화 경로는 변경하지 않는다. 전체 초기화를 운영하려면 5인 활성화 기준선 옵션을 사용하고 신규 가입 시 registry를 유지한다. 기존 사용 이력이 있는 고객 원본은 격리된 정확한 원본 archive/가입 pack 및 ID/공유 상품 참조 대조 후 별도 승인 등록 필요. 최초 원본이 확인되지 않으면 초기화 차단.
