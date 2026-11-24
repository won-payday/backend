# AGENTS.md · backend

이 파일은 이 레포에서 일하는 AI 코딩 도구(Claude Code, Cursor, Copilot, Codex 등)가 따를 규칙입니다.
사람용 설명은 README.md, 팀 규칙 전체는 노션 '팀 컨벤션'에 있습니다.

## 프로젝트

- WON Life Planning: 마이데이터 기반 현금흐름·목표 분석 후 자금 부족 시 대안을 제시하는 서비스의 백엔드
- Java 21, Spring Boot 4.1.x, Spring AI 2.0.x, Spring Data JPA, PostgreSQL 17, Gradle
- 기본 패키지: `com.won.lifeplanning`
- 도메인 패키지 안 구조: `controller / service / repository / domain / dto`

## 명령

| 목적 | 명령 |
|---|---|
| 실행 | `./gradlew bootRun --args='--spring.profiles.active=local'` |
| 테스트 | `./gradlew test` |
| 빌드 | `./gradlew build` |

작업을 마치기 전에 `./gradlew test`를 실행하고, 실패하면 고친 뒤 끝냅니다.

## 반드시 지킬 것

1. **금융 계산은 규칙 기반 Java 코드로만** 작성합니다. 금액·날짜·부족액·대안 비용을 LLM에게 계산시키지 않습니다. 부족 상황 판단과 상품·대안 선택은 `ai/` 패키지의 LLM이 맡되, 금액 계산과 결과 검증은 Java가 합니다. LLM은 계산 도구(tool)가 돌려준 숫자만 쓰고, Java는 LLM의 선택을 검증(후보에 없는 상품 차단, 자격 재확인, 효과 재계산)한 뒤 저장합니다. 부족 유형 ↔ 상품 규칙 매핑은 강제 규칙이 아니라 LLM에 주는 힌트이자, LLM 실패 시 대체 경로용 기본값입니다.
2. **금액은 `long`(원 단위) 또는 `BigDecimal`** 을 씁니다. `double`/`float`로 금액을 다루지 않습니다.
3. **테스트 기대값은 `src/test/resources/fixtures/`의 페르소나 기대값 표**에서 가져옵니다. 기대값을 직접 계산해 만들거나 구현 결과를 그대로 기대값으로 쓰지 않습니다. 표에 없는 경우는 테스트에 `// TODO: 기대값 팀 확인 필요`를 남기고 보고합니다.
4. **DB 스키마는 엔티티로 관리합니다.** Flyway는 쓰지 않고 JPA `ddl-auto: update`가 테이블을 맞춥니다. 엔티티의 테이블·컬럼을 바꾸면 `docs/erd/`도 같은 작업에서 함께 고치고, 결과 보고에 "DB 변경"으로 적습니다. 컬럼 이름 변경·삭제는 자동 반영되지 않으니 팀 공유가 필요하다고 보고합니다.
5. **의존성을 추가하지 않습니다.** `build.gradle`에 라이브러리가 필요하다고 판단되면 코드를 쓰지 말고 이유와 함께 제안만 합니다.
6. **비밀값을 코드에 쓰지 않습니다.** DB 비밀번호, JWT 시크릿, API 키는 환경 변수(`${DB_PASSWORD}` 등)로만 참조합니다. `.env`, `application-local.yml`을 읽거나 내용을 출력하지 않습니다.
7. **API 형식을 지킵니다.** 경로는 `/api/v1/...`, JSON은 camelCase, 응답은 공통 형식 `{ success, data, error }`. 기존 API의 요청·응답을 바꾸면 결과 보고에 "API 변경"으로 따로 적습니다(프론트와 공유해야 함).
8. **요청받은 범위만 수정합니다.** 관련 없는 파일의 포맷팅, 이름 변경, 리팩터링을 하지 않습니다.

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
