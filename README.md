# WON Life Planning · Backend

마이데이터로 불러온 고객의 자산·부채·수입·지출을 바탕으로 미래 현금흐름과 목표 달성 가능성을 계산하고, 자금이 부족한 시점에 실행 가능한 대안을 제시하는 서비스의 백엔드입니다.

- **계산은 규칙 기반 Java 코드**가 맡고, **AI(Spring AI)는 계산 도구 호출과 설명 문장 생성**만 맡습니다.
- 관련 레포: [frontend](https://github.com/won-life-planning/frontend) · [infra](https://github.com/won-life-planning/infra)
- 팀 컨벤션(브랜치·커밋·PR·AI 협업 규칙): [노션 팀 컨벤션](https://app.notion.com/p/4213c9cbb5a480ecaf7df88391ea5bf6)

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

### 1. 필요한 것

- JDK 21
- Docker (로컬 PostgreSQL 실행용)

### 2. 로컬 DB 실행

```bash
docker run -d --name wlp-postgres \
  -e POSTGRES_DB=lifeplanning \
  -e POSTGRES_USER=wlp \
  -e POSTGRES_PASSWORD=wlp-local \
  -p 5432:5432 pgvector/pgvector:pg17
```

`pgvector/pgvector:pg17`은 PostgreSQL 17에 AI 검색용 확장(pgvector)이 들어 있는 이미지입니다. 앱을 처음 실행하면 JPA가 테이블을 만들고, 이어서 `db/init/init.sql`이 pgvector 확장과 JPA가 못 만드는 테이블·인덱스를 만듭니다. 자세한 규칙은 [`docs/erd/DB_RULES.md`](docs/erd/DB_RULES.md)를 봅니다.

### 3. 환경 변수

`.env.example`을 참고해 값을 채웁니다. **실제 값은 커밋하지 않습니다.**

| 이름 | 설명 | 로컬 예시 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 실행 프로필 | `local` |
| `DB_URL` | DB 주소 | `jdbc:postgresql://localhost:5432/lifeplanning` |
| `DB_USERNAME` | DB 계정 | `wlp` |
| `DB_PASSWORD` | DB 비밀번호 | `wlp-local` |
| `JWT_SECRET` | JWT 서명 키 (32자 이상) | 각자 임의 문자열 |
| `OPENAI_API_KEY` | LLM API 키 | 팀 공유 키 (Slack DM으로만 전달) |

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

금융 계산(현금흐름, 부족액, 대안 비용) 테스트의 기대값은 `src/test/resources/fixtures/`의 **페르소나 기대값 표**를 기준으로 합니다. AI가 만든 값을 기대값으로 쓰지 않습니다.

---

## 폴더 구조

```
src/
├─ main/java/com/won/lifeplanning/
│  ├─ global/            공통 (config, security, response, exception)
│  ├─ member/            로그인·고객                     P01
│  ├─ mydata/            동의 범위·동기화, client/(모의 마이데이터)   P02 P03 P07
│  ├─ transaction/       거래내역·분류 (classification/)   P03
│  ├─ asset/             자산·부채·미연결 자산             P03 P04 P06-3
│  ├─ profile/           투자성향·은퇴 시점·소득 변화       P04
│  ├─ goal/              목표·긴급 지출(지출 이벤트)        P04 P06-1 P06-2
│  ├─ analysis/          분석 조건·현금흐름·부족 진단·버전   P08 P09 P17   ← 규칙 기반 계산
│  ├─ alternative/       대안 생성·검증·비교                P10 P11
│  ├─ plan/              대안 선택·계획 저장                P12 P13
│  ├─ product/           상품 정보·연결                     P14
│  ├─ report/            보고서 데이터                      P15
│  ├─ consultation/      PB 상담 신청                       P16
│  ├─ dashboard/         대시보드 조회                      P05 P18
│  └─ ai/                Spring AI (tool/, prompt/, validator/)
│     각 도메인 안: controller / service / repository / domain / dto
├─ main/resources/
│  ├─ application.yml, application-prod.yml
│  ├─ mock/mydata/       페르소나별 모의 마이데이터
│  └─ prompts/           프롬프트 파일
└─ test/
   ├─ java/…             main과 같은 구조
   └─ resources/fixtures/   페르소나 기대값 표
```

P번호는 산출물 시트에 있는 서비스 이용 흐름의 단계 번호입니다.

---

## 개발 규칙 요약

| 항목 | 규칙 |
|---|---|
| 브랜치 | `main`(배포) ← `develop`(통합) ← `feat/#이슈번호-설명` |
| 커밋·PR 제목 | `feat: 긴급 지출 등록 API 추가 (#23)` |
| merge | 작업 브랜치 → develop은 Squash, develop → main은 Merge commit |
| 리뷰 | 1명 이상 승인 + PR 검사·CI 통과 (빨간 X가 있으면 merge하지 않음) |
| 리뷰어 | PR을 열면 자동 지정: 이채원 PR → 성루비(`quipu1`), 그 외 → 이채원(`cheiwonlee`) |
| 리뷰 시간 | 요청받으면 30분 안에 확인. 늦으면 Slack 호출 (호출에 짜증내지 않기) |
| API | `/api/v1/...`, JSON camelCase, 공통 응답 `{ success, data, error }` |
| DB 변경 | 엔티티 수정 + `docs/erd/` 함께 수정, PR 제목 타입 `db:`. 컬럼 이름 변경·삭제는 Slack 공유 후 로컬 DB 초기화 |
| 계산 | 금액·날짜·부족액은 규칙 기반 코드로만. LLM은 설명 생성에만 사용 |
| 비밀값 | 코드·`application.yml`에 직접 쓰지 않음. 환경 변수 사용 |
| AI 도구 | 작업 전 `AGENTS.md`를 따릅니다 |

---

## 배포

`develop` → `main` merge 후 로컬 Jenkins가 빌드합니다.

```
GitHub(main) → Jenkins(빌드·테스트) → Docker Hub(이미지) → AWS SSM → BE EC2 A/B (Docker)
```

마일스톤마다 `main`에 태그와 Release를 남깁니다. (M1 v0.1.0 · M2 v0.2.0 · M3 v0.3.0 · 제출본 v1.0.0)

---

## 담당

| 영역 | 담당 |
|---|---|
| 백엔드 전체, 보안 | 이채원 |
| AI(`ai/`), DB(엔티티·`docs/erd/`) | 박은비 |
| 배포 설정(Dockerfile, Jenkinsfile, workflows) | 성루비 |

리뷰어는 `.github/workflows/auto-reviewer.yml`이 PR 작성자를 보고 자동으로 지정합니다.
