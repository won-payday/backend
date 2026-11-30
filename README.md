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
| AI | Spring AI (OpenAI) | 2.0.x (AI 기능 이슈에서 추가 예정) |
| 보안 | Spring Security + JWT | Boot 관리 버전 |
| 데이터 | Spring Data JPA, PostgreSQL | DB 17 |
| 스키마 관리 | JPA `ddl-auto: update` + ERD 문서 (`docs/erd/`) | Flyway 미사용 |
| API 문서 | springdoc-openapi (Swagger UI) | 3.1.1 |
| 모니터링 | Actuator, Micrometer Prometheus | Boot 관리 버전 |
| 테스트 | JUnit, Mockito | Boot 관리 버전 |
| 빌드 | Gradle (Wrapper) | 8.14.3 |

> 위 버전은 프로젝트 생성일(2026-11-24) 기준으로 고정했습니다. 프로젝트 기간 동안은 올리지 않습니다.

---

## 시작하기

애플리케이션 및 Gradle 프로젝트명은 payday입니다. 기존 DB 접속 설정은 배포 호환성을 위해 유지합니다. 기존 인프라의 DB명·계정 및 WLP 운영 식별자는 호환성을 위해 유지합니다. 배포 이미지에서는 실행 JAR를 `/app/app.jar`로 사용하도록 구성하는 PR #34가 등록되어 있습니다.

### 1. 필요한 것

- JDK 21
- Docker (로컬 PostgreSQL 실행용)

### 2. 로컬 DB 실행

```bash
docker run -d --name wlp-postgres \
  -e POSTGRES_DB=lifeplanning \
  -e POSTGRES_USER=wlp \
  -e POSTGRES_PASSWORD=wlp-local \
  -p 5432:5432 postgres:17
```

### 3. 환경 변수

`.env.example`을 참고해 값을 채웁니다. **실제 값은 커밋하지 않습니다.**

| 이름 | 설명 | 로컬 예시 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 실행 프로필 | `local` |
| `DB_URL` | DB 주소 | `jdbc:postgresql://localhost:5432/lifeplanning` |
| `DB_USERNAME` | DB 계정 | `wlp` |
| `DB_PASSWORD` | DB 비밀번호 | `wlp-local` |
| `JWT_SECRET` | JWT 서명 키 (32자 이상) | 각자 임의 문자열 |
| `OPENAI_API_KEY` | LLM API 키 | 팀 승인 비밀값 전달 경로 사용 |

`application-local.yml`은 `.gitignore`에 들어 있습니다. 로컬 전용 설정은 여기에 둡니다.

### 4. 실행

```bash
./gradlew bootRun --args='--spring.profiles.active=local'
```

| 확인 주소 | 내용 |
|---|---|
| http://localhost:8080/swagger-ui.html | API 명세 (Swagger) |
| http://localhost:8080/actuator/health | 서버 상태 |
| http://localhost:8080/actuator/prometheus | 모니터링 지표 |

### 5. 테스트

```bash
./gradlew test
```

LLM 응답 및 금융 배분 테스트의 기대값은 `src/test/resources/fixtures/`의 **페르소나 기대값 표**를 기준으로 합니다. AI가 만든 값을 기대값으로 쓰지 않습니다.

---

## 폴더 구조

기본 패키지 `com.won.payday`: global, member, mydata, account, transaction, expense, payday, product, allocation, ai, execution, dashboard, notification. 도메인 내부는 필요 시 controller/service/repository/domain/dto를 추가합니다.

- `docs/erd/`: 페이데이 ERD 버전 및 설계 문서
- `docs/api/`: 페이데이 API 계약 (확정 후 등록)
- `docs/archive/life-planning/`: 이전 기획 참고 자료
- `src/main/resources/prompts/`: 공통·전문 AI 프롬프트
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

공통 개발 컨벤션: [CONTRIBUTING.md](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md) (조직 PR #4 병합 후). 병합 전에는 [기존 Notion 합의](https://app.notion.com/p/4213c9cbb5a480ecaf7df88391ea5bf6)와 최신 팀 결정을 따른다.
