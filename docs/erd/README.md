# 페이데이 ERD 관리

원본: [ERD v0.1 (2026-11-30)](https://app.notion.com/p/6bf3c9cbb5a4833f9b2f012987b9e7b4)

v0.1은 18개 테이블의 기존 기준선이며 원본 그대로 `v0.1/`에 등록 예정. 아직 SQL·JPA 원본은 확보하지 않았다. 다음 버전에서 상품/약정/고객 계약 분리, 거래 분류, 납입 이력, 모의 상환 견적, 부분 실행을 검토한다.

각 버전에는 ERD Markdown(Mermaid), 데이터 사전, 확보된 schema/seed SQL, 변경 이력을 둔다. 승인된 최신 버전을 이 README에 명시한다. 실행용 SQL과 문서용 SQL을 혼동하지 않는다. Flyway 미사용 유지; JPA Entity 변경과 ERD 변경을 같은 PR에서 관리한다.
