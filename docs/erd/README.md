# 페이데이 ERD 관리

원본: ERD v0.1 (2026-11-30)

> **TODO:** 기존 ERD v0.1 및 이후 승인된 최신 ERD의 Notion 원본 링크를 버전·기준일·접근 권한 확인 후 추가한다. 현재 URL 미등록. 전체 원본 자료 등록 목록은 [개발 기준](../README.md#원본-링크-등록-체크리스트-후속-작업)을 참조한다.

v0.1은 18개 테이블의 기존 기준선이며 원본 그대로 `v0.1/`에 등록 예정. 아직 SQL·JPA 원본은 확보하지 않았다. 다음 버전에서 상품/약정/고객 계약 분리, 거래 분류, 납입 이력, 모의 상환 견적, 부분 실행을 검토한다.

각 버전에는 ERD Markdown(Mermaid), 데이터 사전, 확보된 schema/seed SQL, 변경 이력을 둔다. 승인된 최신 버전을 이 README에 명시한다. 실행용 SQL과 문서용 SQL을 혼동하지 않는다. Flyway 미사용 유지; JPA Entity 변경과 ERD 변경을 같은 PR에서 관리한다.

공통 기준: [DB_RULES.md](DB_RULES.md). 기존 Life Planning DB 자료는 #31에서 [archive](../archive/life-planning/README.md)로 이동 완료. 현재 Git에 등록된 승인된 페이데이 ERD 버전은 없으며 v0.1 등록 후 갱신한다.
