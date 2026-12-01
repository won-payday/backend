# ERD v2.1 JPA 매핑 구현 (#14)

기준: develop `b57cec375f23576c10100c39316eff1e8e2353f0`의 #48 검토안. 이 작업은 실제 DEV DB 변경이나 기준선 최종 승인을 의미하지 않는다.

- Entity/Repository 39개, 컬럼 641개, 단일 FK 114개를 매핑했다. 각 테이블의 대응은 [jpa_mapping.json](jpa_mapping.json) 참고.
- 복합 FK 12개와 부분/특수 인덱스 4개는 참고 DDL에서 관리한다. JPA 자동 스키마 갱신만으로 구현됐다고 간주하지 않는다.
- 이전 통합 브랜치의 34개 매핑에서 analysis_run, ai_analysis, ai_question의 활성 매핑을 제외하고 finance_connection, payday_notification, product_score_evidence, fund_reservation, allocation_item_funding, allocation_approval, analysis_session, execution_check의 매핑을 추가했다. 구버전 코드는 문서 아카이브 및 이전 커밋에서 확인할 수 있다.
- 업무 버전과 JPA 낙관적 잠금 버전은 분리한다. analysis_session의 UUID는 생성 서비스가 부여해야 하며, 신규 Entity의 @Version 값은 영속화 시 관리한다.
- users 로그인 ID 조회와 급여/생활비 계좌 설정, 동의 및 만기금 미확인 값, 점수 근거와 목적성 재원, 현재 계획 버전 및 과거 실행 증빙을 구분한다.
- 세션 만료/lease/CAS, 승인 및 실행의 트랜잭션, 계좌별 재원 잠금, 운영 데이터 이전은 별도 서비스 구현 및 검증이 필요하다.
- #60 v2.1 Seed 원본은 수정하지 않는다. 격리 검증에서만 scripts/project_seed_v21.py를 사용하여 삭제된 목표 비중 2개 필드를 제외한다. 독립 검산 기대값은 변경하지 않는다.
- #65 통합 커밋 `589920f`에서 최신 참고 DDL/Seed 및 JPA 조회 CI를 통과한 매핑을 #14로 분리했다. #14의 새 CI와 별개다. #60 Seed와 #24 공통 조회 코드가 머지되면 #13에서 격리 DB 통합 검증을 다시 실행한다. 운영 DB에 참고 DDL을 적용하지 않는다.
