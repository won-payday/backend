# #194 발표용 독립 계정 사전 준비

## 범위와 선행 조건

심사위원 4명, 발표자 1명, 예비 1명을 한 배치로 생성한다. 기존 PAYDAY 및 일반 가입자는 유지한다. 학생용은 FE Mock 전용이다. 별도 HTTP API·스키마·의존성 변경은 없으며 실제 QR/PC 접속 코드 발급은 #196, 실제 AI 허용·한도는 #197에서 구현한다. 공개 회원가입 설정과 활성화 승인 조건을 변경하지 않는다.

기본 방식(ROLLING)은 #149/#167의 **등록된 승인 rolling pack**을 사용한다. #208의 별도 PRE_CREDIT 모드는 아래 운영자 전용 준비 절차로만 선택한다. 실제 운영일(KST)과 DB 시계, manifest 승인 및 당일 gzip SHA-256, 기존 금융 원천/약정·완전 조회 검증을 거친다. 실제 모델 성공은 별도 증거이며 pack 승인만으로 단정하지 않는다. 검산/실모델 통과한 시나리오를 팀이 승인한 후 6개 슬롯의 P01~P05를 명시한다. 한 유형을 6개에 배정할 수 있으나 독립 사용자·참조로 생성한다. 오늘의 승인 자료가 없거나 기간 밖이면 생성하지 않는다. 자동 날짜 변경, 미승인 fixture, 고정 자료 fallback 금지.

## 실행 전

1. 같은 SHA의 검토 자료와 JPA/복합 FK/CHECK를 갖춘 **격리 PostgreSQL 17**에서 먼저 실행·검증한다. #70의 실제 DEV 승인, 대상 DB 및 기존 데이터 확인, 백업과 격리 복구, 운영 시간/공유 DB 변경 승인 전 DEV 실행 금지.
2. 공개 가입을 켤 필요는 없다. 실행 중 공유 가입 잠금(149,1)을 사용하며 기존 SG 고객 수와 새 6개를 합친 정원이 승인값 이하여야 한다. 공개 가입 설정의 정원을 높이거나 이미 있는 고객을 삭제하지 않는다. 동일 배치 식별자는 재사용할 수 없고, 충돌 시 전부 거절한다.
3. 운영 PC에서 아래 환경변수를 명시한다. DB URL은 localhost/127.0.0.1, 명시 포트 및 DB명만 허용한다. DEV 실행 전 인프라 담당과 승인된 SSH 터널, 실제 대상 DB, 실행 역할 및 DB 자격 증명의 안전한 전달·주입 경로를 사전 협의한다. 자동 DDL 및 웹 서버/AI 기동 없음. DB 비밀번호는 명령행/레포/메시지/로그에 기록하지 않는다.
   - 실행 역할은 기존 SELECT/INSERT/TEMP 및 필요한 스키마·시퀀스 접근 권한 외에도 `SignupProvisioner`가 `public.product_terms`, `public.savings_benefit`에 거는 `SHARE ROW EXCLUSIVE` 잠금을 획득할 수 있어야 한다. SELECT/INSERT/TEMP만으로는 이 잠금이 허용되지 않는다.
   - 승인된 기존 WAS와 동일한 권한을 갖는 실행 역할을 우선 검토하고, 별도 최소 권한 역할을 쓰는 경우 두 테이블 각각에 잠금에 필요한 테이블 수준 권한(예: UPDATE)이 있는지 확인한다. [PostgreSQL 17 LOCK 공식 문서](https://www.postgresql.org/docs/17/sql-lock.html)에 따르면 MAINTAIN/UPDATE/DELETE/TRUNCATE 중 하나로 해당 잠금을 획득할 수 있다. 실제 기존 약정은 UPDATE/DELETE하지 않으며, 잠금 때문에 DELETE/TRUNCATE 또는 광범위한 관리자 권한을 새로 부여하지 않는다. 역할·권한 변경은 인프라 담당 승인 사항이며 이 CLI가 GRANT하지 않는다.
   - 실제 운영 역할과 동일한 권한의 격리 DB에서 기존 조회·INSERT·TEMP 및 두 테이블의 잠금 획득을 검증한다. 권한 불충족 시 배치 실행을 중단하고 승인된 역할을 확인한다. CI의 기본 검토 DB 계정 성공을 DEV 최소 권한 역할의 검증으로 간주하지 않는다.
4. 실제 WAS의 모의 MyData 설정과 일치하는 약관 버전/동의 유효기간을 사용한다. CLI의 설정은 조회 증빙 검증용이며 실제 WAS 활성화나 약관 동의가 아니다.

| 환경변수 | 입력 |
| --- | --- |
| PAYDAY_DEMO_DB_URL | jdbc:postgresql://127.0.0.1:포트/대상DB |
| PAYDAY_DEMO_DB_NAME | 대상DB (URL과 DB 조회 결과 동일) |
| PAYDAY_DEMO_DB_USERNAME / PAYDAY_DEMO_DB_PASSWORD | 승인된 DB 접속 자격 (비공개) |
| PAYDAY_DEMO_DATE | 당일 KST YYYY-MM-DD |
| PAYDAY_DEMO_BATCH | 운영자가 새로 정한 영문 대문자/숫자 5자리 |
| PAYDAY_DEMO_PERSONAS | 슬롯 1~6 순서의 6개 P01~P05, 쉼표 구분 |
| PAYDAY_DEMO_TOTAL_LIMIT | 기존 SG 고객 포함 전체 승인 상한 (6 이상) |
| PAYDAY_DEMO_MYDATA_TERMS_VERSION / PAYDAY_DEMO_MYDATA_CONSENT_VALIDITY_SECONDS | 승인된 실제 설정과 일치 |
| PAYDAY_DEMO_PLAN_APPROVED | 날짜\|시나리오목록 (운영자가 실제 승인 기록 확인) |
| PAYDAY_DEMO_APPLY_CONFIRM | DB URL\|날짜\|배치키\|시나리오목록\|정원 (대상·백업·승인 확인 후) |

확인값은 운영자가 확인했다는 명시적 선언이지, 팀 승인자를 자동 인증하는 수단이 아니다. 접근 권한은 DB 운영 권한으로 제한한다. 실제 배치 식별자/개인별 매핑은 승인된 로컬 경로로만 전달한다.

```powershell
# 위 값을 승인된 방법으로 모두 주입한 뒤 (실제 값은 GitHub에 기록하지 않음)
$env:PAYDAY_DEMO_PLAN_APPROVED = "$($env:PAYDAY_DEMO_DATE)|$($env:PAYDAY_DEMO_PERSONAS)"
$env:PAYDAY_DEMO_APPLY_CONFIRM = "$($env:PAYDAY_DEMO_DB_URL)|$($env:PAYDAY_DEMO_DATE)|$($env:PAYDAY_DEMO_BATCH)|$($env:PAYDAY_DEMO_PERSONAS)|$($env:PAYDAY_DEMO_TOTAL_LIMIT)"
.\gradlew.bat prepareDemoAccounts --no-daemon
```

Linux는 환경변수를 같은 방식으로 주입 후 `./gradlew prepareDemoAccounts --no-daemon`. Gradle 작업은 별도 JPA validate 컨텍스트와 기존 SignupProvisioner를 사용하며 HTTP 및 AI를 기동하지 않는다.

## 배정과 재실행

| 슬롯 | 역할 |
| --- | --- |
| 1~4 | 심사위원 각 1명 |
| 5 | 발표자 |
| 6 | 예비 |

로그인 ID는 내부 예약 형식 D194 + 5자리 배치 키 + 슬롯 번호(1~6), 기존 영문/숫자 10자리 계약 유지. 공개 가입/중복 확인에서 이 형식은 예약 처리한다. 기존 계정의 로그인 가능 여부는 바꾸지 않는다. DB에서 발급된 고유 ID로 모든 금융 참조가 분리된다. 무작위 256비트 비밀번호는 BCrypt cost 12로 저장하고 원문은 배부·출력하지 않는다. 따라서 새 계정의 실제 접근은 #196 이후 QR/PC 초대로 검증해야 한다.

성공 출력은 `DEMO_ACCOUNT_BATCH_COMMITTED slots=6` 한 줄의 운영 상태로만 기록한다. 원문 비밀번호·해시·DB 접속 정보·실제 고객 식별자 및 SQL은 출력하지 않는다. 실패하면 신규 users/금융 행/신규 약정 모두 롤백(시퀀스 번호 공백은 정상). 같은 배치 재실행은 기존 고객을 성공/재사용으로 간주하지 않고 충돌로 중단한다. 커밋 후 응답 유실 또는 불확실한 종료 시 읽기 전용 쿼리로 운영자가 확인한 후 #196용 매핑을 구성한다.

```sql
-- 승인된 로컬 psql에서만. batch_key는 운영자가 psql 변수로 주입.
SELECT right(login_id,1) AS slot, id AS owner_id, login_id
FROM public.users
WHERE login_id IN (SELECT 'D194' || :'batch_key' || i::text FROM generate_series(1,6) i)
ORDER BY slot;
```

기존 슬롯 삭제/덮어쓰기/공유 archive 전체 복원 금지. 준비 전 0행, 정상 커밋 후 6행과 고유 owner를 기대한다. 일부만 발견되거나 기존 사용 이력이 있으면 운영 중단 후 원인 조사; 다른 배치로 재생성하여 무작정 정원을 소비하지 않는다. 자동 로그인과 약관/기관 연결/첫 설정/모의 실행 승인 절차는 분리한다. 신규 고객은 기존 CONNECT부터 시작한다.

## 검증 및 인수

- 단위: 6개 예약 ID·입력 형식·시나리오·정원. 공개 가입 예약 ID 회귀.
- 격리 CI: 실제 CLI의 JPA/JDBC 구성, 6개 계정 커밋, 독립 검산 P01 잔액·원천 완전 조회, 동일 고객 간 잔액 변경 격리, 중복·정원 거절, 마지막 고객 생성 후 오류 주입 시 전체 롤백과 공통 약정/기존 잔액 불변. CI 결과는 PR에서 확인한다.
- 기존 rolling 금융 CI의 독립 검산·모의 실행 및 가입/로그인 회귀를 별도 유지한다.
- 실제 6계정 시연 배정, P01~P05 중 사용 유형의 실모델 PASS, #196 인증/재로그인 및 두 기기 동시 사용, #197 AI 한도, #161 실제 FE/DEV/금융 실행 회귀: NOT_RUN. 팀 승인과 실제 적용 증거가 없는 상태에서 완료로 표시하지 않는다.


## #208 · 운영자 전용 입금 전 준비 모드 (검토 후보)

발표용 신규 월급 지급은 표준 rolling pack과 다르다. 표준 rolling은 최근 급여가 이미 들어온 상태이므로 기존 금융 자료를 삭제하거나 잔액을 차감해 입금 전 상태로 만들지 않는다. 기존 #194로 만든 계정과 일반 가입 고객은 보존한다. **새로운 배치만** 준비한다.

### 독립 검산 원천

현재 #132의 고정 승인 원천 중 P02 2026-12-07~10을 그대로 사용한다. 6개 슬롯 모두 P02로 복제(동일한 검산 시나리오, 서로 다른 고객/금융 원천). 다른 날짜·다른 페르소나는 미지원이며 원천 확대에 별도 독립 검산/승인 필요.

| 항목 | 계정당 입금 전 | 관리자 지급 후 |
| --- | ---: | ---: |
| 급여계좌 잔액 | 4,700,000원 | 7,500,000원 |
| 당일 신규 급여 | 없음 | 2,800,000원 |
| BANK-004 주 원천 건수 | 21 | 22 |
| 급여 이력 | 이전 3건 | 기존 3건 + 신규 1건 |
| 신규 선택 가능 원금 | 미입금 | 2,800,000원 |
| 필수/재량(독립 P02 fixture) | 신규 원금 확정 전 | 1,000,000 / 1,800,000원 |

원천 시각은 해당일 06:00 KST. 준비와 지급은 당일에만 가능하고 다음 날짜로 자동 이동하지 않는다. 동의·기관 연결·급여 설정 완료를 자동 처리하지 않는다. 관리자 지급은 실제 당일·승인 owner/login/페르소나·회사/급여일·조회·완료/이력·잔액 및 원천 건수를 재검산한다. SG 고객마다 별도의 계좌, 거래 참조 및 지급 이벤트를 생성한다. P02가 실모델에서 정상 동작하는지와 실제 4명 배정은 별도 승인한다.

### 준비 자료 생성 및 승인

같은 검토 SHA의 기존 고정 데이터/독립 기대값/휴일 원문을 hash pin으로 대조하는 생성기를 사용한다. 현재 등록된 승인 manifest와 동일한 P02 입금 전 투영만 허용. 기존 표준/rolling pack과 별도 합성 약정 버전 -PRECREDIT-V1-YYYYMMDD를 사용하여 같은 날짜의 일반 rolling 약정과 충돌하지 않는다. 공유 기존 약정은 수정하지 않는다. 공개 가입 디렉터리에 이 자료를 등록하지 않는다.

```powershell
# 실제 사용할 승인 날짜를 지정한다(예시는 합성 검토 날짜).
node scripts/prepare_demo_precredit_catalog.mjs 2026-12-09 .\build\demo-precredit-review-1209
```

신규 디렉터리에 catalog.json, catalog.sha256, verification.json이 생성된다. 결과는 REVIEW_ONLY이며 생성 성공/CI artifact만으로 운영 승인 아님. 격리 PostgreSQL 검증과 해당 SHA의 증거, 대상 DB/권한/backup 및 복구, 팀의 P02 승인 확인 후 실제 SHA-256을 운영자가 확인한다. 12/09 및 12/10의 격리 6계정/4인 지급 검증을 rolling-postgres CI에 추가했다. 이전 날짜도 정적 생성 후보이지만 신규 배치 실지급 회귀는 별도 검증한다.

### CLI 추가 환경변수

기존 표의 DB URL/DB명/날짜/배치/정원/동의 설정/확인값 전부 동일하게 적용한다. 기존 ROLLING 기본값은 유지한다. 새 배치 키를 쓰고 6개 persona는 P02,P02,P02,P02,P02,P02로 지정한다.

| 변수 | 값 |
| --- | --- |
| PAYDAY_DEMO_MODE | PRE_CREDIT (기본 ROLLING) |
| PAYDAY_DEMO_PRE_CREDIT_CATALOG | 승인된 로컬 catalog.json 경로 |
| PAYDAY_DEMO_PRE_CREDIT_SHA256 | 검토 후 승인한 파일 SHA-256(64자리 소문자) |
| PAYDAY_DEMO_PRE_CREDIT_CONFIRM | DB URL\|날짜\|배치키\|시나리오목록\|정원\|PRE_CREDIT\|승인 SHA-256 |

```powershell
$env:PAYDAY_DEMO_MODE = "PRE_CREDIT"
$env:PAYDAY_DEMO_PERSONAS = "P02,P02,P02,P02,P02,P02"
# 나머지 승인된 기존 변수 및 별도 경로/승인 digest를 실제 운영자가 주입한 뒤:
$env:PAYDAY_DEMO_PLAN_APPROVED = "$($env:PAYDAY_DEMO_DATE)|$($env:PAYDAY_DEMO_PERSONAS)"
$env:PAYDAY_DEMO_APPLY_CONFIRM = "$($env:PAYDAY_DEMO_DB_URL)|$($env:PAYDAY_DEMO_DATE)|$($env:PAYDAY_DEMO_BATCH)|$($env:PAYDAY_DEMO_PERSONAS)|$($env:PAYDAY_DEMO_TOTAL_LIMIT)"
$env:PAYDAY_DEMO_PRE_CREDIT_CONFIRM = "$($env:PAYDAY_DEMO_APPLY_CONFIRM)|PRE_CREDIT|$($env:PAYDAY_DEMO_PRE_CREDIT_SHA256)"
.\gradlew.bat prepareDemoAccounts --no-daemon
```

CLI는 크기 제한·digest·일자·버전·출처 시각·기존 SQL 허용 목록 및 별도 약정 버전 검증, 6명 각각 입금 전 잔액/이전 급여 참조/원천 건수/설정·동의 미생성 검사 후 한 트랜잭션에서 커밋한다. 검토 파일/승인 digest의 신뢰는 운영 승인 책임으로 남는다. 승인되지 않은 외부 파일을 실행하지 않는다. 이미 만들어진 계정에는 적용하지 않는다. 승인된 배정표의 실제 owner/login을 확인한 뒤 #196 QR 및 #205 관리자 allowlist, #197 AI 허용에 연결한다. 기존 발표자/심사위원 초대 사용 중인 계정을 덮어쓰지 않으며 새 배치의 초대권을 별도로 발급한다.

**실제 DB 준비, CI 결과, 실제 P02 실모델·실기기·FE 연결은 아직 검증되지 않은 후보**다. DB 스키마 및 인프라 파일 변경 없음.
