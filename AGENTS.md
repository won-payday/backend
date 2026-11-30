# AGENTS.md · backend

이 파일은 이 레포에서 일하는 AI 코딩 도구(Claude Code, Cursor, Copilot, Codex 등)가 따를 규칙입니다.
사람용 설명은 README.md, 공통 규칙은 조직 CONTRIBUTING.md에 있습니다.

공통 기준: [CONTRIBUTING.md](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md), [공통 AGENTS.md](https://github.com/won-payday/.github/blob/main/AGENTS.md). 조직 PR #4 병합 전에는 기존 Notion 합의와 최신 팀 결정 및 [개정 PR](https://github.com/won-payday/.github/pull/4)을 참조한다.

## 작업 시작 전 필수 확인 (모든 AI 도구 및 GitHub API 작업)

- 반드시 현재 저장소의 AGENTS.md, 적용 경로의 추가 지침, [팀 컨벤션](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md), 최신 develop 및 기존 Issue/PR을 조회한다. 접근 불가 시 확인하지 못한 항목을 보고하고 임의의 양식으로 대체하지 않는다.
- Issue 생성·수정 전 [조직 Issue 템플릿](https://github.com/won-payday/.github/tree/main/.github/ISSUE_TEMPLATE)의 해당 YAML을 실제로 읽고 제목 말머리, 필수 항목, WBS 옵션, 라벨, 담당자를 반영한다. 마일스톤·Projects·Development 연결은 실제 설정을 확인하고 미지원 사항을 보고한다.
- PR 생성·수정 전 [조직 PR 템플릿](https://github.com/won-payday/.github/blob/main/pull_request_template.md)을 실제로 읽고 모든 공통 섹션과 해당 조건부 체크리스트를 채운다. 검증하지 않은 항목을 체크하지 않는다. 제목·브랜치·관련 Issue 번호를 대조한다. 다른 사람의 Issue/PR을 임의 수정하지 않는다.
- 기존 승인 범위, 브랜치/커밋/PR 컨벤션, 리뷰·CI 통과 후 병합 규칙을 그대로 적용한다. 최종 보고에 사용한 템플릿과 확인하지 못한 검증을 명시한다.
- 파일 지침 자동 로딩 여부와 무관하게 위 절차를 수행한다. GitHub API/CLI에서 자동으로 템플릿이 채워진다고 가정하지 않는다.

## 프로젝트

- 우리WON 페이데이: 월급 입금 기반 생활비·대출상환·저축투자 배분 서비스. 최신 기준은 `docs/README.md`.
- Java 21, Spring Boot 4.1.x, Spring AI 2.0.x, Spring Data JPA, PostgreSQL 17, Gradle
- 기본 패키지: `com.won.payday`
- 도메인 패키지 안 구조: `controller / service / repository / domain / dto`

## MVP 범위

월급만 배분, 최근 3개 급여 주기 분석, 별도 비상금 및 소비 코칭 제외. 대출 조회 성공·잔액 0건이면 대출 AI 생략; 조회 실패와 구분. 저축·투자 AI는 하나로 유지하고 전체 보유자산 목표 비중을 사용. 고객 수정은 이번 계획에만 적용. 확정 계획·부분 실행·미실행 기록 유지. 분석 중간 버전 보존 정책은 팀 확정 필요. 이전 Life Planning 문서는 archive 참고용이며 구현 근거가 아닙니다.

## 명령

| 목적 | 명령 |
|---|---|
| 실행 | `./gradlew bootRun --args='--spring.profiles.active=local'` |
| 테스트 | `./gradlew test` |
| 빌드 | `./gradlew build` |

작업을 마치기 전에 `./gradlew test`를 실행하고, 실패하면 고친 뒤 끝냅니다.

## 반드시 지킬 것

1. **MVP 금융 계산과 전략은 LLM이 담당합니다.** 별도 금융 계산 엔진은 후속 개선입니다. 백엔드는 거래 분류·마스킹, 역할별 DTO, AI 호출·JSON 형식/타입 검증, 배분 합계·음수·잔액·중복·ID 검증, 승인 및 모의 실행을 담당합니다. 미확인 값은 null/UNKNOWN, 모의 견적은 실제 견적과 구분합니다. 실제 금융거래를 실행하지 않습니다.
2. **원화 금액은 `long`/`Long`(원 단위), 금리·비율 및 정밀한 중간값은 `BigDecimal`** 을 씁니다. 금리·비중 단위는 DB 관리 규칙의 제안을 팀 합의 후 적용합니다. `double`/`float`로 금액을 다루지 않습니다.
3. **테스트 기대값은 `src/test/resources/fixtures/`의 페르소나 기대값 표**에서 가져옵니다. 기대값을 직접 계산해 만들거나 구현 결과를 그대로 기대값으로 쓰지 않습니다. 표에 없는 경우는 테스트에 `// TODO: 기대값 팀 확인 필요`를 남기고 보고합니다.
4. **DB 스키마는 엔티티로 관리합니다.** Flyway는 쓰지 않고 JPA `ddl-auto: update`를 사용합니다. [DB 관리 규칙](docs/erd/DB_RULES.md)을 따르며 참고용 DDL은 자동 실행하지 않습니다. RAG/pgvector 및 독립 금융 계산 엔진은 후속 개선입니다. 엔티티의 테이블·컬럼을 바꾸면 `docs/erd/`도 같은 작업에서 함께 고치고, 결과 보고에 "DB 변경"으로 적습니다. 컬럼명 변경·삭제·데이터 변환 등은 자동 갱신만으로 안전하게 처리되지 않으므로 사전 공유와 필요한 변경 SQL·검증을 진행합니다. 공유 DEV/배포 DB 전체 초기화는 금지합니다.
5. **의존성을 추가하지 않습니다.** `build.gradle`에 라이브러리가 필요하다고 판단되면 코드를 쓰지 말고 이유와 함께 제안만 합니다.
6. **비밀값을 코드에 쓰지 않습니다.** DB 비밀번호, JWT 시크릿, API 키는 환경 변수(`${DB_PASSWORD}` 등)로만 참조합니다. `.env`, `application-local.yml`을 읽거나 내용을 출력하지 않습니다.
7. **API 형식을 지킵니다.** 경로는 `/api/v1/...`, JSON은 camelCase, 응답은 공통 형식 `{ success, data, error }`. 기존 API의 요청·응답을 바꾸면 결과 보고에 "API 변경"으로 따로 적습니다(프론트와 공유해야 함).
8. **요청받은 범위만 수정합니다.** 관련 없는 파일의 포맷팅, 이름 변경, 리팩터링을 하지 않습니다.

## REST API 설계 참조 규칙

- API 작업 전 [API 관리 문서](docs/api/README.md)에서 승인 상태를 확인하고 승인된 OpenAPI 원본 및 API_RULES를 읽습니다. 미승인 초안은 리뷰에 활용하되 확정 계약으로 간주하지 않습니다.
- REST API와 내부 AI JSON 계약을 분리합니다. API 변경 시 OpenAPI, Controller/DTO, 관련 테스트, 변경 이력을 함께 수정하고 FE에 공유합니다. 실제 Springdoc /v3/api-docs와 설계 원본을 대조합니다.
- 설계용 YAML 등록만으로 실제 Swagger에 자동 반영되지 않습니다. DEV Gateway/보안 설정과 의존성을 승인 없이 바꾸지 않습니다.

## DB 설계 참조 규칙

- DB, Entity, Repository, 데이터 관련 DTO/API 및 AI 입력·출력 계약 작업 전 [ERD 관리 README](docs/erd/README.md)에서 최신 승인 버전을 확인하고 해당 ERD.md, DATA_DICTIONARY.md 및 [DB_RULES.md](docs/erd/DB_RULES.md)를 읽습니다. 참고 DDL이 있으면 대조합니다.
- 승인된 기준선이 없거나 문서가 누락되거나 서로 불일치하면 담당자에게 미확인 사항과 영향 범위를 보고합니다. 미확정 테이블·컬럼·제약조건을 임의로 확정하지 않습니다. 이전 설계/아카이브를 현행 구현 기준으로 사용하지 않습니다.
- 초기 설계 확정은 문서 PR로 분리할 수 있습니다. 실제 스키마 변경 이후에는 ERD·데이터 사전·Entity와 관련 코드, 참고 DDL(있는 경우), 변경 이력을 함께 수정합니다. 버전·승인 상태를 임의로 변경하지 않습니다.
- docs/erd의 SQL을 자동 실행 경로에 넣거나 공유 DB를 초기화하지 않습니다.

## 인프라 연동

- DEV는 대표 Gateway의 동일 출처 /api/v1 라우팅을 통해 WAS:8080에 접근한다. 로컬 개발용 설정을 DEV/PRD에 임의 적용하지 않는다.
- GitHub Actions는 PR 빌드·테스트, 관리자 관리 Jenkins Pipeline은 develop 이미지 빌드·Push·digest 배포를 담당한다. 실제 자동 트리거 및 Pipeline 실행 계약은 인프라 담당자와 확인한다.
- 기존 DB명·계정, 운영 WLP 식별자, Dockerfile/Jenkinsfile 및 배포 스크립트는 호환성을 위해 임의 변경하지 않는다. 변경 필요 시 인프라 담당자와 협의한다.
- 비밀값은 기존 인프라의 승인된 런타임 주입 경로로 WAS에 전달한다. 이미지, 빌드 인자, GitHub 코드, 프론트엔드, 로그에 API 키를 포함하지 않는다. Spring AI 활성화 변수는 PR #38의 계약을 따른다.
- 헬스체크 및 메트릭은 기존 내부 운영 계약을 유지한다. 실제 모델 호출을 헬스체크로 사용하지 않는다.

## 코드 스타일

- 생성자 주입(`@RequiredArgsConstructor`)을 씁니다. 필드 주입(`@Autowired` 필드)은 쓰지 않습니다.
- Controller에는 비즈니스 로직을 두지 않습니다. 검증은 DTO의 Bean Validation으로 합니다.
- Entity를 API 응답으로 바로 반환하지 않고 DTO로 변환합니다.
- 예외는 `global/exception`의 공통 예외와 에러 코드를 사용합니다.
- 주석과 테스트 이름(`@DisplayName`)은 한국어로 씁니다.
- 로그에 개인정보·계좌번호·토큰을 남기지 않습니다. 필요하면 마스킹합니다.

## Git

- 브랜치: `feat/#이슈번호-설명` (feat, fix, refactor, docs, chore, test, hotfix)
- 커밋·PR 제목: `type: 요약 (#이슈번호)` — type은 feat, fix, refactor, test, docs, style, chore, db
- 사람이 요청하지 않으면 commit, push, PR 생성을 하지 않습니다.

## 작업을 끝낼 때 보고할 것

1. 바꾼 파일 목록과 각 변경 이유 (한 줄씩)
2. 실행한 테스트와 결과
3. API 변경, DB 변경(바뀐 엔티티·컬럼), 필요한 의존성 제안이 있으면 따로 표시
4. 확신이 없는 부분, 팀 확인이 필요한 부분

## AI 내부 계약 참조 규칙

- AI 작업 전 [프롬프트 관리](src/main/resources/prompts/README.md), [AI 계약](docs/ai/CONTRACT_README.md), ERD 및 API 승인 상태를 확인합니다. 미승인 v3 후보의 추가 필드는 팀 리뷰 후 확정합니다.
- 역할별 프롬프트와 JSON Schema, Java DTO, 관련 검증 및 독립 기대값 fixture를 함께 변경합니다. AI 원본 응답을 바로 API로 전달하거나 실행 승인으로 간주하지 않습니다. 새 의존성/실제 모델 호출은 별도 승인 범위에서 수행합니다.

## MVP 통합 Draft 작업 경계

- Issue #64 통합 작업은 승인 전 개발용으로만 v2.0/REST/AI 리뷰안을 사용합니다. develop/main에 직접 반영하거나 승인 상태를 바꾸지 않습니다. 선행 PR 및 기존 담당 이슈를 유지하고, 병합 전에 최신 승인 기준과 충돌을 다시 대조합니다.
