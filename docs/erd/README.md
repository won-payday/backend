# 페이데이 ERD 관리

## 현행 설계와 승인 상태

- 현재 Git에 등록된 승인된 페이데이 ERD 버전: **없음**.
- v0.1 (2026-11-30, 기존 18개 테이블)은 최초 원본 기준선으로 보존할 예정입니다. 아직 원본 파일 및 SQL/JPA 원본은 등록되지 않았습니다.
- [v2.1 현행 develop 검토 기준](v2.1/README.md) — 42개 테이블, 666개 컬럼, 단일 FK 114개 + 복합 FK 12개, 명시적 인덱스 15개(일반 13/부분 UNIQUE 2). #154 알림 전용 3테이블·#156 표시 회사명 컬럼 병합. #89 선택 원금 정책 및 #93 급여일·만기 조회, #96 login_id CHECK 전환 및 #114 적용 원천 시각/KEEP CHECK 확장 머지. [#70 DEV 운영 가이드](v2.1/dev-apply/README.md). PostgreSQL 기한부 분석 세션과 최종 적용/승인/실행 저장 분리. 코드 병합과 설계 정식 승인 및 공유 DEV 적용은 별도이며 실제 DB 상태는 미확인. 41개 테이블·660개 컬럼은 이전 검토 이력. [PR 리뷰 처리 내역](v2.1/REVIEW_RESPONSE.md).
- [PR #153 머지](https://github.com/won-payday/backend/pull/153) — develop 41e4e1c, 39개 테이블 / 642개 컬럼 / 논리 CHECK 225조건. `allocation_plan.unallocated_amount` 추가. 코드 병합 확인, 실제 DEV 적용은 미확인. [#70 배포 선행 게이트](v2.1/dev-apply/README.md).
- [v2.0 이전 통합 설계 검토안](archive/v2.0/README.md) — 34개 테이블, 554개 컬럼. 이전 설계이며 최신 구현 기준이 아닙니다. 관련 [Issue #47](https://github.com/won-payday/backend/issues/47).
- 기존 Life Planning 자료는 [archive](../archive/life-planning/README.md)에 보존하며 현행 설계로 사용하지 않습니다.

> 내부 ERD 원본은 팀 자료에서 확인하고 접근 불가 시 보고합니다. GitHub에 내부 Notion/Sheets/Drive URL을 추가하지 않습니다. [개발 기준](../README.md#내부-원본-자료-관리).

## 파일 구성

아래는 관리 구조입니다. v2.0은 archive/v2.0에 보관했으며, v0.1 원본 및 changes는 등록 예정입니다.

```text
docs/erd/
├── README.md
├── DB_RULES.md
├── CHANGELOG.md
├── v0.1/                  # 최초 원본 기준선 (등록 예정)
│   ├── ERD.md
│   └── DATA_DICTIONARY.md
├── v2.1/                  # 현행 develop 검토 기준
│   ├── ERD.md / DATA_DICTIONARY.md / schema.sql / schema_model.json
│   └── README.md 및 계산·저장·검증 계약
├── archive/v2.0/          # 이전 통합 설계 (보관)
│   ├── ERD.md
│   ├── DATA_DICTIONARY.md
│   ├── schema.sql         # 참고용 DDL
│   ├── MYDATA_MAPPING.md / .csv
│   ├── schema_model.json
│   ├── IMPLEMENTATION.md
│   ├── SOURCES.md / VALIDATION.md / CHANGELOG.md
│   ├── README.md
│   └── ERD_OVERVIEW.svg
└── changes/               # 승인된 변경 SQL (필요 시)
    └── YYYYMMDD_description.sql
```

| 파일 | 역할 | 필수 여부 |
| --- | --- | --- |
| ERD.md | Mermaid erDiagram 기반 관계도. GitHub에서 렌더링하고 텍스트로 리뷰 | 필수 |
| DATA_DICTIONARY.md | 테이블·컬럼·제약조건·업무 의미·출처 | 필수 |
| schema.sql | PostgreSQL 17 참고용 DDL, Entity 매핑과 대조 | 권장 |
| seed.sql | 모의 데이터 초기값. 실제 고객 데이터 금지 | 필요 시 |
| ERD.png / .dbml / .drawio | 기존 설계 도구 원본 또는 이미지 | 선택 |
| CHANGELOG.md | 버전별 상태·변경 사유·영향·Issue/PR | 필수 |

ERDCloud, dbdiagram, Draw.io 등 기존 설계 도구는 그대로 사용해도 됩니다. 확정본은 Mermaid와 데이터 사전으로 등록하며 이미지/PDF만으로 대체하지 않습니다. DBML 또는 도구 원본은 보조 자료로 관리하고 상충 시 담당자에게 확인합니다. 대형 ERD는 도메인별 Mermaid 블록과 전체 관계 요약으로 분리할 수 있습니다.

## 데이터 사전 필수 항목

- 테이블 역할, 생성/갱신 시점, 컬럼명과 업무 의미.
- PostgreSQL 타입(길이/정밀도), PK/FK 대상, NULL, DEFAULT, UNIQUE/CHECK/INDEX, 관계의 카디널리티 및 삭제 정책.
- 상태값/Enum, 원화·금리·비율 단위, 미확인/누락과 0의 구분.
- 데이터 출처(고객 입력/모의 마이데이터/상품 약정/AI 출력), 확인 상태 및 기준일, 개인정보 처리.
- 관련 Entity/DTO/API/AI 입력 및 변경 영향. 미확정 사항은 TBD로 표시하고 임의 확정하지 않습니다.

## 버전 및 변경 이력

- v0.1 원본을 확보한 후 가능한 그대로 보존합니다. 통합 설계의 실제 버전 번호는 승인 시 확정합니다(v2.0 제안).
- 주요 승인 기준선만 버전 폴더로 보존합니다. 사소한 수정마다 폴더를 복제하지 않고 Git commit/PR로 추적합니다. 승인된 과거 기준선은 덮어쓰지 않습니다.
- 현재 승인된 버전 및 파일 링크를 이 README에 갱신하고, [CHANGELOG.md](CHANGELOG.md)에 버전·상태(초안/리뷰 중/승인/폐기)·변경 이유·추가/변경/삭제·영향 범위·관련 Issue/PR을 기록합니다.
- 설계가 변경되는 경우에는 기존 기준선과 달라진 부분을 PR에 설명합니다. 변경 중인 초안을 최신 승인 버전으로 표시하지 않습니다.

## 등록 및 변경 절차

1. WBS 3.3 Issue로 변경 대상·근거·영향·담당자를 명시합니다.
2. 최초 기준선/통합 설계는 문서 PR로 먼저 검토·승인할 수 있습니다. 승인 후 Entity/Repository 구현을 시작하고 불일치를 보고합니다.
3. 구현 이후 실제 스키마 변경은 ERD·데이터 사전·Entity·관련 Repository/DTO/API/AI 계약/fixture를 같은 PR에서 수정합니다. 실제 스키마 변경 PR 제목은 db: 요약 (#이슈번호), 문서만 변경하는 PR은 docs:를 사용합니다.
4. 로컬 PostgreSQL에서 실제 컬럼·타입·제약·기존 데이터 영향을 확인하고 결과를 기록합니다. 참고 DDL이 있으면 대조합니다.
5. 팀원 1명 이상 승인, 필요한 CI 통과 후 develop에 병합합니다. README의 승인 기준선과 변경 이력을 갱신합니다.

## 실행용 SQL과 문서용 SQL

Flyway는 사용하지 않으며 JPA Entity와 ddl-auto: update로 스키마를 관리합니다. docs/erd 아래 SQL은 참고용/검토용이며 자동 실행하지 않습니다. schema.sql을 src/main/resources에 임의로 복사하지 않습니다. seed/fixture는 실제 금융 개인정보 없이 작성합니다. 기존 데이터의 이름 변경·삭제·변환 등은 사전 승인, 변경 SQL, 백업 및 복구 검증이 필요하며 공유 DB 전체 초기화는 금지합니다.

상세 공통 기준: [DB_RULES.md](DB_RULES.md).

- #154 병합 이력: #153 머지 기준 39/642에 알림 전용 3개 테이블·23개 컬럼 추가(42/665), CHECK 231조건, 기존 금융 원천 및 #153 저장 계약 보존. 실제 운영 승인·적용은 별도.

- #155/#156 병합 이력: 42개 테이블 / 666개 컬럼 / CHECK 231조건. 표시 회사명 nullable 컬럼 1개 추가. 승인/실제 DEV 적용 별도.

- #206 검토 후보(미병합·미승인): 42/666에서 43/670, CHECK 231→233. 금융 Seed 551행 유지. `presentation_state` 별도 익명 행사 상태/TTL, 고객 FK 없음. [검토 기준](v2.1/README.md#206-발표-운영-상태-검토-후보). 실제 DEV 적용 전 승인·백업·격리 검증 필요.
