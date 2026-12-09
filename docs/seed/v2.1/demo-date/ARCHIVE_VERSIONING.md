# 초기 합성 DB archive 버전 및 재사용 (#185)

**적용 조건:** PR 팀 리뷰·CI 및 실제 재사용 workflow 성공 후 사용한다. 기존 동일 SHA 경로는 계속 유효하다. 운영 이력 DB/배포 설정은 변경하지 않는다.

## 버전 구분

- `source_commit`: 최초 성공한 develop 생성 run의 SHA. 기존 COMMIT_SHA, ZIP/dump SHA-256, TOC, pending manifest는 수정하지 않는다.
- `data_version`: `scripts/verify_demo_archive.py`의 스키마(Entity/domain, ERD SQL/JSON), 금융 Seed/약정, 날짜·원천 생성/검증, mock 리소스, 독립 기대값, 빌드·설정 등의 Git tree 경로/모드/blob SHA를 정렬해 해시한 값. 일반 서비스/인증/문서 변경은 보통 동일하지만 경로 분류만으로 호환성을 보장하지 않는다. 신규 생성 원천 경로가 생기면 두 생성 workflow의 push 경로와 검사 목록을 함께 갱신한다. 세 목록의 순서·중복·지원 문법은 `verifier-tests`에서 자동 대조한다. GitHub `**/`는 0개 이상의 디렉터리, `*`는 `/`를 넘지 않는 경로 조각으로 해석하며, 현재 사용하지 않는 문법은 명시적으로 거절한다.
- `target_commit`: 실제 검증 대상 develop SHA. 배포 이미지/FE 호환성과 별도로 기록한다.

| 변경 | 실행 |
| --- | --- |
| 관련 PR | 기존 날짜별 Java/금융/복원 회귀 유지. CI 내부 임시 dump는 계속 사용하지만 배포용 archive는 업로드하지 않음 |
| 데이터 관련 develop push | 두 날짜별 workflow 자동 생성(표준 5, P02 입금 전 4, P03 검증 전용) |
| 일반 코드/문서 변경 | 새 dump를 만들지 않고 필요 날짜/variant를 선택해 기존 archive와 새 코드의 호환성을 검증 |
| 자료 없음·만료·원천 변경·검증 실패 | 기존 Run workflow → develop 생성 경로, 새 증거 확인 |

push 경로 필터는 자동 생성 편의 기능이다. 변경 감지 누락·실패·취소 또는 미확인 경로가 있으면 재사용 검증의 출처/원천 지문/실제 복원 및 회귀가 모두 성공해야 하며, 불확실하면 재생성한다. GitHub 경로 필터만을 배포 승인으로 간주하지 않는다.

## 기존 archive 사용 방법

1. 동일 저장소의 성공한 develop 표준 또는 P02 입금 전 **생성** run에서 필요한 날짜의 원본 artifact를 확인한다. PR run, 만료 artifact, 호환성 증빙 run은 사용하지 않는다.
2. [Reuse initial demo archive verification](https://github.com/won-payday/backend/actions/workflows/archive-compatibility.yml) → Run workflow → develop. `source_run_id`, 날짜, variant를 선택한다. 필요한 날짜/variant마다 독립 실행. 12/06 P02 전용은 없다.
3. run의 대상 SHA를 확인한다. 출처(생성 workflow, develop, 성공, ancestor), 원천 지문, ZIP digest 및 내부 COMMIT_SHA/SHA256SUMS/TOC, P02 pending manifest 일치를 강제하고 빈 격리 PostgreSQL 17에 복원한다. 기존 검증 스크립트, Hibernate validate를 사용하는 날짜별 HTTP/Java 회귀(표준 6건 또는 P02 1건, 실패/skip 0), 실제 모의 커밋/입금 후 원본 재복원 및 전체 fingerprint 대조 성공 시에만 `compatibility-<variant>-<date>` JSON 증빙을 업로드한다. 새 운영 dump는 생성/업로드하지 않는다.
4. 원래 생성 run/artifact ID·ZIP/dump digest, data_version, 대상 SHA, 호환성 run/결과/증빙, 날짜/variant 및 원본 archive를 함께 보존한다. 기존 자료의 COMMIT_SHA를 대상 SHA로 바꾸지 않는다. 자료는 14일 만료 전 보존하고, GitHub 재사용 검증은 살아 있는 원본 artifact를 요구한다. 만료되면 새로 생성한다.
5. 최종 실제 AI/보안/FE·DEV 검증은 target_commit 기준으로 별도 수행한다. 원천·날짜가 맞는 새 격리 review DB만 사용. 검증 성공이 DEV 복원/공개 가입 승인을 뜻하지 않는다. 기존 DEV가 호환되면 유지하고, 실제 교체는 #70의 백업·보존·쓰기 중단·승인 및 권한/세션/이미지 확인 절차를 그대로 적용한다. 가입자/사용 이력 DB에는 초기 Seed 검증이나 archive 전체 복원을 하지 않는다.

자동 배포 구조·운영 DB·AI 설정 변경 없음. 실제 재사용 workflow를 성공시키기 전에는 동일 SHA 생성·복원 기준을 유지한다.
