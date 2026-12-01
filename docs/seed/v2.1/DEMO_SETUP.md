# 기존 DEV DB 최초 적재 및 시연 운영안 (#53 / #3 / #13 / #15)

> 최신 방향: 백엔드 담당자 확인에 따르면 DEV에 기존 업무 테이블·데이터가 없으므로, 인프라 담당자가 구축한 **기존 DEV PostgreSQL과 WAS/WEB을 그대로 사용**한다. 별도 시연 인스턴스·DB·라우팅 변경은 필수가 아니다. 실제 DB 상태와 권한은 적용 직전 직접 확인한다. 실제 DEV에 적용한 기록은 아직 없다. PRD는 대상에서 제외한다.

## 1. 역할과 현재 기준

- Infra는 기존 PostgreSQL/네트워크/Compose/Jenkins/배포 및 접속 권한을 관리한다. BE는 Entity, DB 제약 및 Seed, 인증과 시연 상태를 구현·검증한다. [Infra README](https://github.com/won-payday/infra/blob/develop/README.md), [DB 관리 규칙](../../erd/DB_RULES.md) 기준. 새 인프라 설정/접속 경로/DB명/계정 변경을 요구하지 않는다.
- 현재 서버의 실제 DB_URL·DB명·권한·배포 상태는 저장소의 로컬 기본값만으로 확정할 수 없다. BE 담당자가 이미 승인된 SSH/DB 접속 경로와 DML/DDL 권한을 보유하면 최초 적재 및 확인을 직접 수행할 수 있다. 접속 권한과 변경 권한은 별개다. 실제 비밀값은 승인된 로컬 환경에서만 사용한다.
- Flyway 미사용, JPA ddl-auto:update 유지. 참고 DDL 전체를 DEV에서 실행하지 않으며, 필요한 제약은 Entity 보완 우선 및 #13 검토를 거친 최소 변경 SQL만 사용한다. Infra 규칙의 직접 DDL 금지 원칙을 임의로 우회하지 않는다. 변경 SQL이 필요하면 적용 주체·승인 경로만 사전 확인한다.

## 2. 최초 적용 순서

| 순서 | 담당 | 작업 |
| --- | --- | --- |
| 1 | BE | #66과 #60 머지 완료. #13에서 Hibernate로 실제 생성한 빈 검증 DB의 39개 업무 테이블·641개 컬럼, 타입/기본값/PK·FK·CHECK·UNIQUE·인덱스를 참고 ERD와 대조한다. 현재 CI의 참고 DDL 선적재 성공만으로 Hibernate 생성 성공을 단정하지 않는다. |
| 2 | BE | 최신 #66 Entity 배포 전 #13 격리 검증 및 승인된 최소 변경 SQL 적용 경로 확정. 복합 FK 12개, 부분 UNIQUE INDEX 4개, 실제 DB DEFAULT 등의 차이를 검증한다. 특히 planned_cashflow.direction은 Java 초기값 OUT과 DB DEFAULT가 다르며 Seed INSERT가 DB 기본값을 이용한다. |
| 3 | BE/Infra | 승인된 기존 배포 경로로 최신 BE를 DEV에 반영. 기존 접속 환경을 이용해 실제 DB 및 스키마를 확인한다. 신규 인프라를 생성하지 않는다. |
| 4 | BE | JPA 생성 결과를 점검하고 승인된 보완 경로로 제약을 반영한다. 기존 테이블/행이 예상과 다르거나 권한 부족이면 중단한다. 적용 전 백업·복구 또는 빈 DB 상태 확인을 남긴다. |
| 5 | BE | #13의 DEV용 1회 적재 절차로 상품 24행 → 고객 491행(합성 과거 적금 조회 근거 3건 포함)을 입력하고 총 515행 및 원천 데이터/고객 소유권/미확인 상태 검증. 중복/부분 성공 시 자동 덮어쓰기 금지. 초기화된 운영 DB에 참고 DDL, 검토용 SQL을 직접 실행하지 않는다. |
| 6 | BE | #15에서 사용할 BCrypt 인코더 규격에 맞춘 시연용 해시를 임시 주입해 P01의 로그인 ID만 payday로 변경. 같은 내부 고객 ID 유지. 실제 로그인·초기 진입·세 기관 동의·급여/생활비 계좌 설정을 FE와 검증한다. |

실행 직전 DBeaver SQL Editor 등에서 아래 **읽기 전용** 조회로 접속 대상을 확인할 수 있다. 기존 승인된 접속 설정을 사용하며 실제 비밀번호를 Git/채팅에 올리지 않는다.

```sql
SELECT current_database(), current_user, current_schema();
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
ORDER BY table_name;
```

실제 업무 테이블 생성·제약 반영·Seed 입력은 개발자 로컬에서 연결할 수 있다는 사실만으로 자동 승인된 것이 아니다. 팀 DB 규칙 및 부여된 권한 안에서 실행한다. 일반 Seed 적재는 1회 수동 실행하고 Jenkins 배포/앱 재시작마다 자동 반복하지 않는다.

**실행 경계:** 원본 seed_products.sql, seed_customers.sql, verify_seed_counts.sql, verify_integrity.sql의 payday_seed_review 가드는 그대로 유지한다. #13 [최초 적용 절차](../../erd/v2.1/DB_REVIEW_WORKFLOW.md)의 `scripts/dev_seed_v21.py --mode dev` 경로는 승인된 빈 DEV에서만 사용하며, 직접 DDL 금지 원칙에 따른 별도 승인과 검증이 필요하다. 활성화는 `scripts/activate_demo_account.py --dev`의 초기 Seed·스키마 확인 후에만 수행한다. 실제 DEV 적용은 아직 미실행이다.

## 3. F01 시연 계정

- 원본/CI P01~P05와 58건 독립 기대값은 보존한다. 최초 적재 후 원본 비활성 계정 검증을 마친 뒤 DEV에서만 P01의 동일 users.id를 유지하며 login_id를 payday로 변경한다. 다른 고객 및 금융 데이터 복제 없음.
- #15에서 raw BCryptPasswordEncoder(권장 cost 12, 현재 검토 스크립트 허용 10~14, $2a$/$2b$/$2y$)의 해시 생성·matches 및 sentinel 거절을 맞춘다. 검토 스크립트는 평문·기본값을 허용하지 않는다.
- BE 담당자가 자신의 PC의 승인된 도구로 해시를 생성하고 적재 작업에만 PAYDAY_DEMO_PASSWORD_HASH를 임시 주입한다. WAS/Jenkins에 영구적인 시연 비밀번호 환경 변수를 추가할 필요는 없다. 실제 평문/해시는 코드·문서·CLI 인자·출력·로그에 남기지 않는다. 기존 승인된 비밀관리 경로 사용. 인프라에 구현 방법을 별도로 문의할 필요는 없으며 필요한 실행 권한만 확인한다.
- [활성화 스크립트](../../../scripts/activate_demo_account.py)는 변경 전 초기 합성 고객과 미설정 상태를 검사하고 COPY stdin으로 해시를 전달한다. 기본 실행은 검토 DB, 명시적 --dev 경로는 #13 전체 스키마 및 초기 Seed 검증과 대상 확인을 거친 경우에만 허용한다.
- 실제 로그인, 잘못된 비밀번호 401, JWT 및 초기 CONNECT 분기는 #15/#16/#18의 통합 테스트에서 확인한다. 공개 운영 서비스(PRD)에서는 이 계정을 활성화하지 않는다.

## 4. 반복 시연: DEV 전용 초기화 버튼 (후속 구현 제안)

별도 시연 DB/서버 복원을 매번 요구하지 않는다. 프론트의 초기화 버튼에서 인증된 DEV 전용 백엔드 초기화 API를 호출하는 방식을 우선 제안한다. API 경로 예시는 POST /api/v1/demo/reset이며, 현재 활성 REST 계약 30개에는 포함되지 않은 **미구현·미합의 제안**이다. FE/BE가 합의하고 별도 이슈로 구현한다.

| 대상 | 초기화 범위 |
| --- | --- |
| payday 사용자 | 동일 내부 ID, 로그인 ID 및 해시 유지 |
| 동의·계좌 설정·알림 | P01 원본의 미연결/미설정 상태로 복원 |
| 임시 분석 및 승인·모의 실행 | 해당 시연 고객의 임시 세션 및 시연에서 생성한 상태만 의존성 순서에 맞춰 정리 |
| 금융 원천 | P01의 모의 잔액·거래·대출·적금·보유·기존 확보금을 원본 초기 상태로 복원 |
| 다른 고객·공개 상품·독립 기대값 | 변경 금지 |

서버 측 DEV 명시적 활성화 및 인증된 지정 시연 고객/소유권 제한, PRD 경로 비활성화, 사용자 확인, 실행 중 분석/실행 차단과 락/동시성, 트랜잭션 롤백, 이전 JWT·임시 상태·FE 캐시 정리, 반복 호출/타 고객 보존 테스트가 필수다. 전체 DB TRUNCATE/DROP/초기화 또는 실제 거래 기록 삭제 기능으로 구현하지 않는다. 이는 합성 DEV 시연 데이터에 한정하며 실제 업무 기록의 보존 정책은 유지한다. 구현 전에는 전체 DB 리셋 대신 승인된 고객별 복원 절차로 대응한다.

## 5. 남은 작업 및 확인

- #13: [초기 적용 도구 및 검증](../../erd/v2.1/DB_REVIEW_WORKFLOW.md)의 최신 CI/팀 승인 및 실제 DEV 작업 전 대상·권한·백업/복구 확인. 기존 DB명·Compose·Jenkins는 유지한다.
- #15: BCrypt 기반 인증 및 실제 F01 초기 진입.
- FE/BE: 시연 초기화 기능/응답/상태 전환 확정.
- Infra: 기존 배포·접속 권한/필요 시 승인된 변경 SQL 적용 경로만 확인. 실제 DEV 조작은 아직 미실행. CI PostgreSQL 이미지 태그/digest는 기존 인프라 승인 버전 확인 후 정합화.
