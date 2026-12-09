# 우리WON 페이데이 · Backend

우리은행 급여 거래를 기준으로 다음 급여일까지 생활비·필수 납부를 확보하고 대출 추가 상환 및 저축·투자 배분안을 제안하는 모의 금융 서비스입니다.

- MVP는 이번 급여 중 고객 선택 원금만 배분합니다. 기존 잔액·미배분 월급·목적성 확보금·월급 외 유입은 배분 재원에서 제외합니다. 최근 3개 완료 급여 주기, 필수 생활비·약정 원리금·적금 자동납입·증권 정기이체를 먼저 확인합니다. 대출 미보유와 조회 실패를 구분합니다.
- 최신 AI 목표는 공통 분석 및 세 친구의 독립 배분안 검산 후 첫 발표 3개, 고객 요청 조합별 의견(기본 7회, 최대 19회)입니다. 고정 9턴 방식은 이전 계약이며 현재 develop에 첫 발표 3개 후 요청형 의견 경로가 병합되었습니다. 기존 검산 기반 공개 문장과 #150 미병합 자연어 후보, 실제 모델·DEV 검증을 구분합니다. [AI 계약 및 구현 경계](docs/ai/personas-v5/README.md).
- 금융 계산·검증은 Java 백엔드, AI는 검증된 사실에 기반한 전략 판단·설명 담당입니다. 실제 금융거래를 수행하지 않으며 고객 승인 후 실행도 모의입니다. 중간 분석·후보·질문·대화는 PostgreSQL analysis_session에 임시 저장하고 적용·취소·만료 시 삭제하며, 급여별 최종 적용안과 승인·실행 결과만 영구 보관합니다.
- [최종 제출본 정합화 및 잔여 검증](docs/FINAL_DELIVERY.md) · [개발 기준](docs/README.md) · [ERD 관리](docs/erd/README.md) · [DB 관리 규칙](docs/erd/DB_RULES.md) · [프롬프트 관리](src/main/resources/prompts/README.md)
- [#13 DB 검증 및 기존 DEV 최초 적용](docs/erd/v2.1/DB_REVIEW_WORKFLOW.md): 참고 DDL과 실제 Hibernate 생성/보완·Seed 적재를 구분합니다. 실제 DEV는 승인된 대상·권한·복구 절차 확인 후에만 적용합니다.
- 관련 레포: [frontend](https://github.com/won-payday/frontend) · [infra](https://github.com/won-payday/infra)
- 팀 컨벤션: [GitHub](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md)

---

## 소프트웨어 아키텍처

도메인별 패키지와 계층형 아키텍처를 기반으로 화면·API·업무 로직·외부 연계·데이터 저장의 책임을 분리합니다.

![우리WON 페이데이 소프트웨어 아키텍처](docs/architecture/payday_architecture_vector.svg)

> 2026-12-02 MVP 목표 설계 그림입니다. 최신 인증/AI/DB 계약 및 실제 배포 상태는 [최종 산출물 정합화](docs/FINAL_DELIVERY.md)에서 별도로 확인합니다. 점선은 목표 설계 또는 개발 중인 구성 요소를 나타내며, 실제 구현 상태는 최신 develop을 참고합니다. 인프라 구성은 [infra 저장소](https://github.com/won-payday/infra)를 참고하세요.

[SVG 원본](docs/architecture/payday_architecture_vector.svg) · [draw.io 편집용 원본](docs/architecture/payday_architecture_vector.drawio)

**LLM 공급자 분리:** Java 금융 계산·검증과 `LlmClient` 호출 경계를 분리합니다. #120의 WAS 설정은 none(기본)/openai/gemini를 지원하며 실제 공급자·모델 승인 및 DEV 배포는 별도입니다. [AI 개발 가이드](docs/ai/README.md) · [공급자 교체 및 내부망 전환 목표](docs/architecture/LLM_PORTABILITY.md).

---

## 기술 스택

| 구분 | 기술 | 버전 |
|---|---|---|
| 언어 | Java | 21 (LTS) |
| 프레임워크 | Spring Boot | 4.1.2 |
| AI | Spring AI (OpenAI 호환: OpenAI/Gemini) | 2.0.0 |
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

위 명령은 대화형 CMD용입니다(배치 파일에서는 %%i). 직접 개인 임의 문자열 32자 이상을 설정해도 됩니다. JWT 인증 필터 및 브라우저 쿠키 경로가 병합되어 있으며 실제 DEV 인증과 개인 테스트를 구분합니다.

- set으로 설정한 변수는 현재 CMD와 자식 프로세스에만 적용되므로 새 CMD에서는 다시 설정합니다.
- .env.example은 예시 파일입니다. Spring Boot가 .env 파일을 자동 로드하지 않습니다. IDE에서 실행한다면 Run Configuration의 Environment variables에 동일한 값을 설정합니다.
- 개인 로컬 DB 예시 비밀번호와 JWT 키는 공유 DEV/PRD에서 사용하지 않습니다. 실제 키와 비밀번호는 Git, 채팅, 로그에 기록하지 않습니다.
- Spring AI는 기본 비활성화 상태에서 API 키 없이 일반 기능을 개발할 수 있습니다. 승인된 키를 사용하는 연결 확인 및 런타임 설정은 [AI 개발 가이드](docs/ai/README.md)를 참고하세요. v5 금융 분석의 실제 호출은 별도 통합 및 승인 전 금지합니다.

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

---

## 폴더 구조

기본 패키지 `com.won.payday`: global, member, mydata, account, transaction, expense, payday, product, allocation, ai, execution, dashboard, notification. 도메인 내부는 필요 시 controller/service/repository/domain/dto를 추가합니다.

- `docs/erd/`: 페이데이 ERD 버전 및 설계 문서
- `docs/api/`: 페이데이 API 계약 (확정 후 등록)
- `docs/archive/life-planning/`: 이전 기획 참고 자료
- `src/main/resources/prompts/`: v5 성향별 AI 프롬프트 검토안
- `src/main/resources/mock/mydata/`: 모의 고객 데이터
- `src/test/resources/fixtures/`: 독립 검산 기대값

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
| 계산 | Java 금융 계산·검증, AI 전략 판단·비교·설명. 기존 독립 검산 기준 유지 |
| 비밀값 | 코드·`application.yml`에 직접 쓰지 않음. 환경 변수 사용 |
| AI 도구 | 작업 전 `AGENTS.md`를 따릅니다 |

---

## 배포

DEV 기준: GitHub Actions에서 PR 빌드·테스트 및 리뷰를 완료한 뒤, 관리자 관리 일반 Jenkins Pipeline에서 develop 소스를 빌드하고 Docker Hub에 SHA 태그로 Push한 다음 이미지 digest를 배포 스크립트에 전달합니다.

```
GitHub(develop) → Jenkins → Docker Hub → deploy.sh was <image-digest> → DEV WAS
```

대표 Gateway가 동일 출처 /api/v1 요청을 WAS:8080으로 전달합니다. 내부 Actuator 헬스체크 및 메트릭 경로는 외부에 임의 공개하지 않습니다. 배포 시 기존 DB 및 JWT 환경 변수를 사용하고, 로컬 기본값을 공유 환경에 사용하지 않습니다. AI는 기본 OFF이며 기존 비밀 관리 경로에 맞춰 WAS 런타임에서만 설정합니다. #120의 [공급자 설정](docs/ai/README.md#dev-배포-연동) 및 [배포 전 확인표](docs/ai/DEV_AI_PREFLIGHT.md)를 따릅니다. 등록표 승인 전에는 실제 모델을 호출하지 않습니다.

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

공통 개발 컨벤션: [CONTRIBUTING.md](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md). 이미 확정된 최신 정책과 실제 구현·배포 상태는 [개발 기준](docs/README.md)에서 구분합니다.
