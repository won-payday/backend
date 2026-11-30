# 우리WON 페이데이 · Backend

우리은행 급여 거래를 기준으로 다음 급여일까지 생활비·필수 납부를 확보하고 대출 추가 상환 및 저축·투자 배분안을 제안하는 모의 금융 서비스입니다.

- MVP는 월급만 분석합니다. 최근 3개 급여 주기, 거래 분류·마스킹(백엔드), 전문 AI 3종 및 총괄 AI를 현재 기준으로 사용하며 최종 호출 구조는 팀 결정에 따릅니다. 대출 조회 성공 및 잔액 있는 대출 0건이면 대출 AI를 생략합니다.
- 금융 계산과 전략은 LLM이 담당하며 백엔드는 데이터 조회·전처리·응답 형식/타입 및 기본 무결성 검사·고객 승인·모의 실행을 담당합니다. 독립 금융 계산 검증은 후속 개선입니다. 실제 금융거래는 하지 않습니다.
- [개발 기준](docs/README.md) · [ERD 관리](docs/erd/README.md) · [DB 관리 규칙](docs/erd/DB_RULES.md) · [프롬프트 관리](src/main/resources/prompts/README.md)
- 관련 레포: [frontend](https://github.com/won-payday/frontend) · [infra](https://github.com/won-payday/infra)
- 팀 컨벤션: [GitHub (조직 PR #4 병합 후)](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md)

---

## 기술 스택

| 구분 | 기술 | 버전 |
|---|---|---|
| 언어 | Java | 21 (LTS) |
| 프레임워크 | Spring Boot | 4.1.2 |
| AI | Spring AI (OpenAI) | 2.0.0 (통합 Draft 기준) |
| 보안 | Spring Security + JWT | Boot 관리 버전 |
| 데이터 | Spring Data JPA, PostgreSQL | DB 17 |
| 스키마 관리 | JPA `ddl-auto: update` + ERD 문서 (`docs/erd/`) | Flyway 미사용 |
| API 문서 | springdoc-openapi (Swagger UI) | 3.1.1 |
| 모니터링 | Actuator, Micrometer Prometheus | Boot 관리 버전 |
| 테스트 | JUnit, Mockito | Boot 관리 버전 |
| 빌드 | Gradle (Wrapper) | 8.14.3 |

> 위 버전은 프로젝트 생성일(2026-11-24) 기준으로 고정했습니다. 프로젝트 기간 동안은 올리지 않습니다.

---

## 시작하기 — 로컬 개발 환경 (Windows CMD 기준)

처음 실행하는 팀원은 아래 1~7단계를 순서대로 진행합니다. 이미 설치한 프로그램이나 복제한 저장소는 다시 설치/복제하지 않아도 됩니다. 여기서 사용하는 DB는 **개인 PC의 모의 개발 DB**입니다. 공유 DEV/PRD 서버에 이 명령을 실행하지 않습니다.

### 담당자별 준비 범위

| 담당 | 개인 개발 환경 |
|---|---|
| 백엔드 | Git, JDK 21, Gradle Wrapper; 로컬 DB 연동 시 Docker Desktop/PostgreSQL 17 |
| AI·금융 데이터 | BE 환경 + 동일 Seed v1.1/독립 검산 사용; 실제 모델 호출은 승인된 키와 별도 설정 |
| 프론트엔드 | FE 레포 가이드의 Node 환경; 공유/개인 BE API 또는 mock 사용, 필요하지 않으면 JDK/DB 설치 생략 |
| 인프라 | 공유 DEV/PRD, Jenkins, Docker/AWS 및 비밀 관리; 개인 로컬 설정과 분리 |

Gradle Wrapper와 Docker 컨테이너를 사용하므로 별도 Gradle/Windows PostgreSQL 설치는 불필요합니다. 모든 팀원이 검증 DB를 별도 구축할 필요는 없으나 각자 담당 기능을 테스트할 환경은 필요합니다.

### 1. 필요한 프로그램 설치 (최초 1회)

| 프로그램 | 필요 여부 | 설치 및 역할 |
|---|---|---|
| Git | 필수 | [Git for Windows](https://git-scm.com/download/win) — 소스 내려받기 |
| JDK 21 | 필수 | [Eclipse Temurin](https://adoptium.net/temurin/releases/?version=21) — Java 컴파일·실행. Windows용 JDK (JRE 아님), PC 아키텍처에 맞는 설치 파일 선택 |
| Docker Desktop | 필수 (이 가이드 기준) | [Windows 설치 안내](https://docs.docker.com/desktop/setup/install/windows-install/) — 로컬 PostgreSQL 컨테이너 실행. 설치 중 WSL 2 관련 안내가 나오면 공식 안내에 따라 설정·재부팅 |
| IntelliJ IDEA 또는 VS Code | 선택 | 코드 편집 및 디버깅. IntelliJ에서는 Project SDK와 Gradle JVM을 JDK 21로 설정 |
| DBeaver | 선택 | DB 테이블·데이터 확인. DB 서버를 실행하는 프로그램은 아님 |
| 웹 브라우저 | 필수 | Swagger와 헬스체크 확인 |

Gradle은 저장소의 Gradle Wrapper(gradlew.bat)가 내려받으므로 별도 설치하지 않습니다. PostgreSQL은 Docker로 실행하므로 Windows용 PostgreSQL 서버를 따로 설치할 필요가 없습니다. Backend만 실행할 때 Node.js, npm, pgAdmin, OpenAI API Key는 필요하지 않습니다.

설치 후 시작 메뉴에서 **명령 프롬프트(CMD)**를 새로 엽니다. 아래 코드 블록은 Windows CMD 기준이며 명령 앞의 프롬프트나 설명은 입력하지 않습니다.

```cmd
git --version
java -version
javac -version
docker --version
```

Java와 javac 모두 21인지 확인합니다. 다른 버전이 출력되면 `where java`, `where javac`로 경로를 확인하고 Windows 환경 변수 JAVA_HOME(JDK 설치 폴더, bin 제외)과 Path(%JAVA_HOME%\bin)을 정리한 뒤 CMD를 다시 엽니다. 기존 JDK를 무조건 삭제할 필요는 없습니다.

### 2. 프로젝트 내려받기 (최초 1회)

CMD에서 프로젝트를 저장할 폴더로 이동한 후 실행합니다. Private 저장소이므로 팀 GitHub 계정의 접근 권한이 필요합니다.

```cmd
git clone https://github.com/won-payday/backend.git
cd backend
git switch develop
```

이미 clone한 팀원은 기존 backend 폴더에서 다음을 실행합니다. 작업 브랜치나 수정 중인 파일이 있으면 먼저 보존하고, 임의로 reset/삭제하지 않습니다.

```cmd
git status
git switch develop
git pull --ff-only origin develop
```

`dir gradlew.bat`로 현재 폴더에 Wrapper가 있는지 확인합니다. 다음 명령은 최초 실행 시 Gradle 배포본을 내려받을 수 있습니다.

```cmd
gradlew.bat --version
```

Java 21 및 Gradle Wrapper 버전을 확인합니다. 다운로드에는 인터넷 연결이 필요합니다.

### 3. Docker Desktop 실행 (매일 개발 시작 시)

Windows 시작 메뉴에서 Docker Desktop을 직접 실행합니다. Docker Engine이 실행될 때까지 기다린 뒤 CMD에서 확인합니다.

```cmd
docker info
docker ps -a
```

Docker Desktop을 설치한 것만으로 DB가 실행되는 것은 아닙니다. Docker Engine과 PostgreSQL 컨테이너가 모두 실행되어야 합니다.

### 4. PostgreSQL 17 준비 및 실행

현재 애플리케이션 이름은 payday이지만 기존 인프라 호환성을 위해 로컬 DB명과 계정은 유지합니다.

| 항목 | 로컬 개발 기본값 |
|---|---|
| 컨테이너 | wlp-postgres |
| 이미지 | postgres:17 |
| 호스트/포트 | localhost:5432 |
| DB명 | lifeplanning |
| 사용자 | wlp |
| 비밀번호 | wlp-local (개인 로컬 모의 DB 전용) |

**A. docker ps -a에 wlp-postgres가 없는 경우에만 최초 생성:**

```cmd
docker run -d --name wlp-postgres -e POSTGRES_DB=lifeplanning -e POSTGRES_USER=wlp -e POSTGRES_PASSWORD=wlp-local -p 127.0.0.1:5432:5432 -v wlp-postgres-data:/var/lib/postgresql/data postgres:17
```

처음에는 이미지 다운로드가 필요할 수 있습니다. 로컬 포트만 공개하고 named volume으로 DB 데이터를 유지합니다. 이미 같은 이름의 볼륨을 사용하는 경우에는 기존 데이터와 설정을 확인한 후 사용합니다.

**B. 기존 wlp-postgres가 Exited 상태라면 시작:**

```cmd
docker start wlp-postgres
```

**C. 이미 Up 상태라면 새로 만들거나 시작할 필요가 없습니다.**

DB가 실제로 준비됐는지 확인합니다.

```cmd
docker ps --filter name=wlp-postgres
docker port wlp-postgres 5432/tcp
docker exec wlp-postgres pg_isready -U wlp -d lifeplanning
```

Up 상태, 호스트 5432 포트 매핑, accepting connections가 확인되어야 합니다. 초기화 중이라면 잠시 후 다시 확인합니다. pg_isready는 서버 준비 상태만 확인하며 계정/비밀번호 인증까지 보장하지는 않습니다.

```cmd
docker exec -it wlp-postgres psql -h 127.0.0.1 -U wlp -d lifeplanning -W -c "SELECT 1;"
```

비밀번호 입력 요청 시 위 로컬 비밀번호를 입력하고 결과 1을 확인합니다. 기존 컨테이너의 계정/DB 설정이 다르다면 새로 만들거나 데이터를 삭제하지 말고 기존 설정을 확인합니다. POSTGRES_* 환경 변수는 새 DB 초기화 시 적용되며 이미 초기화된 DB의 계정을 변경하지 않습니다.

### 5. 환경 변수 설정 (서버를 실행할 CMD 창에서)

현재 develop의 application.yml은 로컬 DB 기본값을 제공합니다. 이전 작업에서 다른 DB 주소가 설정되어 있을 수 있으므로 개인 로컬 DB로 명시합니다.

```cmd
set "DB_URL=jdbc:postgresql://localhost:5432/lifeplanning"
set "DB_USERNAME=wlp"
set "DB_PASSWORD=wlp-local"
set "SPRING_PROFILES_ACTIVE=local"
```

JWT 기능 개발에 대비해 개인 로컬 전용 임의 키를 설정합니다. 예시 명령은 CMD에서 Windows PowerShell을 호출하여 임의의 64자리 16진수 키를 생성합니다.

```cmd
for /f %i in ('powershell -NoProfile -Command "[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')"') do @set "JWT_SECRET=%i"
```

위 명령은 대화형 CMD용입니다(배치 파일에서는 %%i). 직접 개인 임의 문자열 32자 이상을 설정해도 됩니다. 현재 JWT 인증 필터는 별도 기능 작업 범위입니다.

- set으로 설정한 변수는 현재 CMD와 자식 프로세스에만 적용되므로 새 CMD에서는 다시 설정합니다.
- .env.example은 예시 파일입니다. Spring Boot가 .env 파일을 자동 로드하지 않습니다. IDE에서 실행한다면 Run Configuration의 Environment variables에 동일한 값을 설정합니다.
- 개인 로컬 DB 예시 비밀번호와 JWT 키는 공유 DEV/PRD에서 사용하지 않습니다. 실제 키와 비밀번호는 Git, 채팅, 로그에 기록하지 않습니다.
- 통합 Draft에 Spring AI PR #38을 반영했습니다. AI는 기본 비활성화 상태이며 실제 호출이 필요한 경우 [AI 개발 가이드](docs/ai/README.md)의 승인된 설정을 사용합니다.

### 6. Backend 실행

backend 폴더에서 아래 명령을 그대로 복사합니다. 스마트 따옴표(곡선형 따옴표)가 아닌 일반 ASCII 큰따옴표를 사용합니다.

```cmd
gradlew.bat bootRun --args="--spring.profiles.active=local"
```

PowerShell을 사용하는 경우에는 앞에 .\를 붙입니다.

```powershell
.\gradlew.bat bootRun --args="--spring.profiles.active=local"
```

PowerShell에서 환경 변수를 설정할 때는 CMD의 set 대신 `$env:DB_URL = "jdbc:postgresql://localhost:5432/lifeplanning"`처럼 $env:변수명 문법을 사용합니다. CMD 설정이 다른 PowerShell 창으로 자동 전달되지는 않습니다.

macOS/Linux는 Docker Engine을 실행하고 동일한 DB 준비 명령을 사용한 뒤 필요한 환경 변수를 export하고 `./gradlew bootRun --args='--spring.profiles.active=local'`로 실행합니다.

정상 기동 시 로그에 활성 프로필 local, HikariPool 시작 완료, Tomcat started on port 8080, Started PaydayApplication 등이 표시됩니다. bootRun이 계속 실행 중인 것은 서버가 요청을 기다리고 있기 때문입니다. CMD 창을 닫거나 Ctrl+C를 누르면 서버가 종료됩니다.

### 7. 브라우저에서 정상 동작 확인

| 주소 | 확인 내용 |
|---|---|
| [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health) | HTTP 200 및 status UP 확인 |
| [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html) | API 문서 화면 |
| [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs) | OpenAPI JSON |
| [http://localhost:8080/actuator/prometheus](http://localhost:8080/actuator/prometheus) | 모니터링 지표 |

```cmd
curl.exe http://localhost:8080/actuator/health
```

`{"status":"UP"}`이면 현재 헬스체크 기준 정상입니다. 현재 기능 개발 전에는 Swagger에 업무 API가 없을 수 있으며, 보안 설정상 루트(/) 또는 인증 필요 API의 401/403은 DB 연결 실패를 의미하지 않습니다.

### 매일 개발 시작·종료 순서

| 시작 | 종료 |
|---|---|
| 1. Docker Desktop 실행 | 1. Backend CMD에서 Ctrl+C |
| 2. docker start wlp-postgres (정지된 경우) | 2. 필요 시 docker stop wlp-postgres |
| 3. DB 준비 확인 | 3. 다른 작업이 없다면 Docker Desktop 종료 |
| 4. backend 폴더에서 환경 변수 설정 | 컨테이너 및 데이터 볼륨은 삭제하지 않음 |
| 5. gradlew.bat bootRun 실행 및 health 확인 | |

### 자주 발생하는 오류와 해결 방법

| 오류·증상 | 확인 및 해결 |
|---|---|
| git/java/docker 명령을 찾을 수 없음 | 프로그램 설치 및 PATH 확인 후 새 CMD 열기 |
| Docker daemon 연결 실패 | Docker Desktop 실행, Engine 및 WSL 2 상태 확인 |
| localhost:5432 Connection refused / SQLState 08001 | Docker Desktop, docker ps -a, docker port, pg_isready 확인. DB 미실행/포트 매핑 문제를 먼저 해결 |
| Unable to determine Dialect without JDBC metadata | 앞선 DB 연결 오류의 후속 증상일 수 있음. Hibernate Dialect를 임의 변경하지 말고 DB 연결부터 확인 |
| 컨테이너 이름 중복 | docker ps -a에서 기존 wlp-postgres 확인 후 docker start. 삭제·재생성하지 않음 |
| 5432 포트 사용 중 | netstat -ano \| findstr :5432 로 확인. 기존 PostgreSQL을 임의 종료하지 말고 담당자와 포트/DB_URL 조정 |
| password authentication failed / database does not exist | DB_URL, DB_USERNAME, DB_PASSWORD 및 기존 컨테이너 초기화 설정 확인. DB 초기화 금지 |
| 8080 포트 사용 중 | netstat -ano \| findstr :8080 로 확인. 기존 Backend 실행을 정상 종료하고 다시 실행 |
| 활성 프로필이 곡선형 따옴표를 포함한 local로 표시 | 일반 큰따옴표를 사용하는 위 bootRun 명령으로 재실행 |
| 한글 로그가 깨짐 | CMD에서 chcp 65001 후 재실행하거나 UTF-8 터미널 사용. 인코딩 문제와 DB 연결 오류는 별개 |
| Gradle 다운로드 실패 | 인터넷/프록시 및 JDK 21 확인. Gradle 버전을 임의 변경하지 않음 |
| Health DOWN 또는 서버 기동 실패 | docker logs --tail 50 wlp-postgres 및 서버 로그의 최초 ERROR/Caused by 확인. 비밀값·개인정보를 가리고 공유 |

### 테스트 및 빌드

별도 CMD에서 backend 폴더로 이동한 후 실행합니다.

```cmd
gradlew.bat test
gradlew.bat build
```

테스트에 DB 연결이 필요한 경우 개인 로컬 또는 테스트 전용 DB 설정을 확인합니다. 공유 DEV/PRD DB를 테스트 대상으로 사용하지 않습니다. LLM 금융 배분 테스트의 기대값은 `src/test/resources/fixtures/`의 팀 독립 기대값을 기준으로 하며 AI가 정답을 만들지 않습니다.

### 금융 데이터 검증 전용 DB (PR #60)

이 절차는 금융 데이터·AI 입력·DB 연동을 개발하는 담당자용입니다. 일반 BE 개발은 기존 lifeplanning DB를 사용하며, FE는 API/mock을 사용하는 경우 개인 DB·JDK가 필요하지 않습니다. 공유 DEV/PRD는 인프라 담당자와 협의합니다. **개인 로컬 DB에만 실행**하고, 이미 성공한 DB를 다시 만들거나 초기화하지 않습니다.

현재 PR #48/#50/#52/#60은 미병합입니다. 작업 중인 파일은 보존한 후, 처음 Seed 검증 브랜치를 받는 경우:

~~~cmd
git status
git fetch origin
git switch --track "origin/feat/#53-product-customer-seed"
~~~

이미 해당 브랜치가 있으면 git switch "feat/#53-product-customer-seed" 후 git pull --ff-only로 최신 문서를 가져옵니다. GitHub 권한 필요. PR #60 병합 후에는 승인된 develop을 사용합니다.

~~~cmd
gradlew.bat --version
gradlew.bat test
gradlew.bat build
docker ps -a
docker exec wlp-postgres pg_isready -U wlp -d lifeplanning
~~~

BUILD SUCCESSFUL은 빌드 및 포함된 테스트 성공이고, DB 적재 성공이나 모든 AI 검산 성공을 뜻하지 않습니다.

최초 1회: wlp-postgres가 실행 중이며 payday_seed_review DB가 아직 없을 때만 아래를 실행합니다. DB가 존재하면 우선 기존 적재 결과를 조회합니다. 기존 DB/볼륨 삭제 금지.

~~~cmd
docker exec wlp-postgres createdb -U wlp payday_seed_review
git show 2197b624f7ae956f2a2bf4eaedd4e4fe1c9fb0ec:docs/erd/v2.0/schema.sql > "%TEMP%\payday-schema-review.sql"
docker exec -i wlp-postgres psql -U wlp -d payday_seed_review -v ON_ERROR_STOP=1 < "%TEMP%\payday-schema-review.sql"
docker exec -i wlp-postgres psql -U wlp -d payday_seed_review -v ON_ERROR_STOP=1 < docs\seed\v1\seed_products.sql
docker exec -i wlp-postgres psql -U wlp -d payday_seed_review -v ON_ERROR_STOP=1 < docs\seed\v1\customer\seed_customers.sql
~~~

git show가 실패하면 git fetch origin 후 ERD #48 커밋/파일을 확인하고 중단합니다. 세 SQL은 각각 COMMIT과 오류 없음 확인. 상품 SQL과 고객 SQL은 동일 v1.1 사용. Q001~Q003은 고객 SQL에 포함되므로 seed_repayment_quotes.sql은 추가 실행하지 않습니다. 기존 v1 데이터 또는 고객이 있으면 중복 방지 오류가 발생할 수 있습니다. 자동 삭제·덮어쓰기 금지.

**이미 적재 성공한 경우에는 아래 확인만 실행합니다.** 검증 스크립트는 조회 전용이며 기대 건수와 달라도 DB를 수정하지 않습니다.

~~~cmd
docker exec -i wlp-postgres psql -U wlp -d payday_seed_review -v ON_ERROR_STOP=1 < docs\seed\v1\verify_seed_counts.sql
~~~

DBeaver: localhost:5432 / payday_seed_review / 기존 wlp 로컬 계정. 이 DB는 참고 DDL 검증용이고 앱의 기본 lifeplanning DB가 아닙니다. 실제 도메인 Entity가 구현되기 전 bootRun으로 검증 DB의 스키마를 자동 변경하지 않습니다.

| 주요 테이블 | 기대 건수 |
|---|---:|
| financial_product | 5 |
| users | 5 |
| bank_account | 6 |
| bank_transaction | 106 |
| finance_sync | 75 |
| savings_contract / savings_deposit | 4 / 36 |
| loan / loan_repayment_quote | 2 / 3 |
| card_bill / securities_holding | 16 / 2 |

- [Seed 사용 가이드](docs/seed/v1/README.md) · [고객 데이터](docs/seed/v1/customer/README.md) · [독립 검산](docs/seed/v1/VERIFICATION.md) · [정합성 및 실행 증빙](docs/seed/v1/review/INTEGRATION_CHECK_2026-12-01.md).
- 합성 고객 P01(전체 기능), P02(대출 조회 성공 0건), P03(필수자금 부족), P04(우대 인정 직전), P05(일부 조회 실패). 실제 고객/거래 데이터 아님.
- 2026-12-01 작성자 제공 로컬 로그에서 Gradle test/build, DDL/상품/고객 COMMIT, 상품 COUNT=5 확인. 원격 PR #60의 기존 CI/규칙 검사도 성공. 전체 테이블 개별 조회 및 Repository/DTO/실제 LLM 58건 검산은 별도. 로컬 로그에는 git rev-parse 결과가 없으므로 정확한 실행 SHA는 직접 증명되지 않음.

---

## 폴더 구조

기본 패키지 `com.won.payday`: global, member, mydata, account, transaction, expense, payday, product, allocation, ai, execution, dashboard, notification. 도메인 내부는 필요 시 controller/service/repository/domain/dto를 추가합니다.

- `docs/erd/`: 페이데이 ERD 버전 및 설계 문서
- `docs/api/`: 페이데이 API 계약 (확정 후 등록)
- `docs/archive/life-planning/`: 이전 기획 참고 자료
- `src/main/resources/prompts/`: 공통·전문 AI 프롬프트
- `src/main/resources/mock/mydata/`: 모의 고객 데이터
- `src/test/resources/fixtures/`: 독립 검산 기대값
- `docs/seed/v1/`: PR #60 상품·고객 JSON, SQL, 검산 가이드 및 정합성 검증 기록

---

## 개발 규칙 요약

| 항목 | 규칙 |
|---|---|
| 브랜치 | `main`(배포) ← `develop`(통합) ← `feat/#이슈번호-설명` |
| 커밋·PR 제목 | `feat: 급여 배분 시작 API 추가 (#23)` |
| merge | 작업 브랜치 → develop은 Squash, develop → main은 Merge commit |
| 리뷰 | 1명 이상 승인 + PR 검사·CI 통과 (빨간 X가 있으면 merge하지 않음) |
| 리뷰어 | PR을 열면 자동 지정: 이채원 PR → 성루비(`quipu1`), 그 외 → 이채원(`cheiwonlee`) |
| 리뷰 시간 | 요청받으면 30분 안에 확인. 늦으면 Slack 호출 (호출에 짜증내지 않기) |
| API | `/api/v1/...`, JSON camelCase, 공통 응답 `{ success, data, error }` |
| DB 변경 | 엔티티 수정 + `docs/erd/` 함께 수정, PR 제목 타입 `db:`. 데이터 영향 변경은 사전 공유 및 [DB 관리 규칙](docs/erd/DB_RULES.md) 준수 |
| 계산 | MVP 금융 계산·전략은 LLM. 백엔드는 형식·합계·잔액·중복 등 기본 무결성 검증 |
| 비밀값 | 코드·`application.yml`에 직접 쓰지 않음. 환경 변수 사용 |
| AI 도구 | 작업 전 `AGENTS.md`를 따릅니다 |

---

## 배포

DEV 기준: GitHub Actions에서 PR 빌드·테스트 및 리뷰를 완료한 뒤, 관리자 관리 일반 Jenkins Pipeline에서 develop 소스를 빌드하고 Docker Hub에 SHA 태그로 Push한 다음 이미지 digest를 배포 스크립트에 전달합니다.

```
GitHub(develop) → Jenkins → Docker Hub → deploy.sh was <image-digest> → DEV WAS
```

대표 Gateway가 동일 출처 /api/v1 요청을 WAS:8080으로 전달합니다. 내부 Actuator 헬스체크 및 메트릭 경로는 외부에 임의 공개하지 않습니다. 배포 시 기존 DB 및 JWT 환경 변수를 사용하고, 로컬 기본값을 공유 환경에 사용하지 않습니다. AI 활성화와 API 키는 [Spring AI PR #38](https://github.com/won-payday/backend/pull/38)의 환경 변수 계약을 기존 비밀 관리 경로에 맞춰 주입합니다.

저장소 Jenkinsfile과 실제 관리자 Pipeline Script의 SCM/브랜치 설정 일치 여부, 실제 DEV 배포·롤백·Webhook 상태는 인프라 담당자와 확인합니다. 자동 실행을 완료했다고 간주하지 않습니다. PRD(main → AWS) 흐름은 별도 인프라 검증 후 확정합니다.

참조: [BE PR #34](https://github.com/won-payday/backend/pull/34), [infra #8](https://github.com/won-payday/infra/issues/8).

마일스톤마다 `main`에 태그와 Release를 남깁니다. (M1 v0.1.0 · M2 v0.2.0 · M3 v0.3.0 · 제출본 v1.0.0)

---

## 담당

| 영역 | 담당 |
|---|---|
| 백엔드 전체, 보안 | 이채원 |
| AI 프롬프트·계약, DB 협업 | 이채원 (DB 보완 설계: 최낙준) |
| 배포 설정(Dockerfile, Jenkinsfile, workflows) | 성루비 |

리뷰어는 `.github/workflows/auto-reviewer.yml`이 PR 작성자를 보고 자동으로 지정합니다.

공통 개발 컨벤션: [CONTRIBUTING.md](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md) (조직 PR #4 병합 후). 병합 전에는 기존 Notion 합의와 최신 팀 결정을 따른다.

## MVP 통합 개발 (Draft)

이 브랜치는 미승인 ERD #48, REST #50, AI #52, Spring AI #38, Seed #60을 통합한 검토용 브랜치입니다. 승인·공유 DEV 배포를 의미하지 않습니다. 실제 모델 호출 설정과 보안은 [AI 개발 가이드](docs/ai/README.md), [AI 계약](docs/ai/CONTRACT_README.md)을 참조합니다. 기존 선행 PR의 리뷰와 통합 후 중복 변경/충돌 확인을 유지합니다.
