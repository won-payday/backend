# AGENTS.md · backend

이 파일은 이 레포에서 일하는 AI 코딩 도구(Claude Code, Cursor, Copilot, Codex 등)가 따를 규칙입니다.
사람용 설명은 README.md, 공통 규칙은 조직 CONTRIBUTING.md에 있습니다.

공통 기준: [CONTRIBUTING.md](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md), [공통 AGENTS.md](https://github.com/won-payday/.github/blob/main/AGENTS.md). 공통 개발 규칙은 조직 기본 브랜치의 문서를 작업 시점에 조회한다. 이미 확정된 최신 팀 정책은 이전 버전의 문구보다 우선한다. 관련 조직 PR은 변경 이력으로 확인하되, 리뷰·병합 상태를 이 지침에 고정하지 않는다.

## 작업 시작 전 필수 확인 (모든 AI 도구 및 GitHub API 작업)

- 반드시 현재 저장소의 AGENTS.md, 적용 경로의 추가 지침, [팀 컨벤션](https://github.com/won-payday/.github/blob/main/CONTRIBUTING.md), 최신 develop 및 기존 Issue/PR을 조회한다. 접근 불가 시 확인하지 못한 항목을 보고하고 임의의 양식으로 대체하지 않는다.
- Issue 생성·수정 전 [조직 Issue 템플릿](https://github.com/won-payday/.github/tree/main/.github/ISSUE_TEMPLATE)의 해당 YAML을 실제로 읽고 제목 말머리, 필수 항목, WBS 옵션, 라벨, 담당자를 반영한다. 마일스톤·Projects·Development 연결은 실제 설정을 확인하고 미지원 사항을 보고한다.
- PR 생성·수정 전 [조직 PR 템플릿](https://github.com/won-payday/.github/blob/main/pull_request_template.md)을 실제로 읽고 모든 공통 섹션과 해당 조건부 체크리스트를 채운다. 검증하지 않은 항목을 체크하지 않는다. 제목·브랜치·관련 Issue 번호를 대조한다. 다른 사람의 Issue/PR을 임의 수정하지 않는다.
- 최신 확정 결정 → 팀 지정 기능 명세·기획/AI 원문 → 현행 저장소 계약·코드 순으로 기획 정합성을 판단한다. 작업마다 실제 develop HEAD와 대상 브랜치, 관련 Issue/PR의 현재 상태 및 변경 파일·테스트를 다시 조회한다. 문서의 고정 커밋·PR 상태·검증 결과는 해당 시점의 이력일 뿐 현재 상태가 아니다. 구현·병합·배포·검증을 구분하고 접근 불가 시 미확인으로 보고한다.
- 기존 승인 범위, 브랜치/커밋/PR 컨벤션, 리뷰·CI 통과 후 병합 규칙을 그대로 적용한다. 최종 보고에 사용한 템플릿과 확인하지 못한 검증을 명시한다.
- 파일 지침 자동 로딩 여부와 무관하게 위 절차를 수행한다. GitHub API/CLI에서 자동으로 템플릿이 채워진다고 가정하지 않는다.

## 프로젝트

- 우리WON 페이데이: 월급 입금 기반 생활비·대출상환·저축투자 배분 서비스. 최신 기준은 `docs/README.md`.
- Java 21, Spring Boot 4.1.x, Spring AI 2.0.x, Spring Data JPA, PostgreSQL 17, Gradle
- 기본 패키지: `com.won.payday`
- 도메인 패키지 안 구조: `controller / service / repository / domain / dto`

## MVP 범위

이번 급여 중 고객 선택 원금만 배분, 최근 3개 완료 급여 주기 분석. 기존 잔액·미배분 급여·기존 목적성 확보금·월급 외 유입금은 생활비·선택 예산·배분 합계에서 제외. 생활비(해당 주기 미납 카드 포함)·약정 원리금·적금 자동납입·증권 정기이체 우선 배정, 기관 자동처리분 KEEP. 급여일 1~31·말일→직전 영업일, 알림·거래처 선택, 계약 만기일은 상품 약정 조건으로서 Java의 이자·우대조건 계산에 사용하고, 만기 지급액·지급 예정일·지급 상태는 자산 조회·캘린더 전용으로 생활비·선택 예산·배분 재원과 AI 입력에서 제외. 생활비와 추가 여유금 구분, 장기 비상금 목표는 범위 밖. 공통 분석 AI 1개 + 푸딩·위비·두지 성향별 AI, 별도 총괄 없음. 증권계좌 입금까지만 모의 실행하며 매수하지 않음. 대출 미보유와 조회 실패 구분, 세 분야 공통 분석 유지. 목표 점수 설정 없음, 현재 구성 지표 유지. 세 후보 전부 VALID 및 첫 발표 3개 후 선택 가능, 고객이 요청한 조합만 반박/재반박을 생성하는 목표 계약(기본 7회, 최대 19회, 질문/계산/재시도 제외). 현재 구현 상태는 docs/api/README.md 참조. 중간 분석·후보·질문·대화·비교는 PostgreSQL analysis_session 한 행에 임시 저장하고 적용·취소·만료 시 삭제. 급여별 마지막 적용안과 승인·실행 증빙만 영구 보관. [저장 계약](docs/erd/v2.1/STORAGE_CONTRACT.md). 완료 거래가 있는 계획 단순 덮어쓰기 금지. 최신 P01~P05 정상 시연 Seed와 선택 원금 독립 기대값을 사용하고, 구정책 58건의 원본·예외 fixture는 별도 보존한다. 기획 설명·화면 Mock은 실제 시연 정답으로 사용하지 않는다. 이전 Life Planning 문서는 archive 참고용.

## 명령

| 목적 | 명령 |
|---|---|
| 실행 | `./gradlew bootRun --args='--spring.profiles.active=local'` |
| 테스트 | `./gradlew test` |
| 빌드 | `./gradlew build` |

작업을 마치기 전에 `./gradlew test`를 실행하고, 실패하면 고친 뒤 끝냅니다.

## 반드시 지킬 것

1. **현행 정책(12/04)에서 금융 계산·검증은 Java 백엔드 담당, AI는 검증값 기반 전략 판단·비교·설명 담당입니다.** CALC 요청은 백엔드에서 검증·계산하고 미확인 값 확정 금지. 백엔드는 거래 분류·마스킹, 역할별 DTO, AI 호출·JSON 형식/타입 검증, 배분 합계·음수·잔액·중복·ID 검증, 승인 및 모의 실행을 담당합니다. 미확인 값은 null/UNKNOWN, 모의 견적은 실제 견적과 구분합니다. 실제 금융거래를 실행하지 않습니다.
2. **원화 금액은 `long`/`Long`(원 단위), 금리·비율 및 정밀한 중간값은 `BigDecimal`** 을 씁니다. 금리·비중은 DB 관리 규칙과 백엔드 개발 계약을 따릅니다. v5의 contract_rate/fee_rate/bonus_rate는 DECIMAL_RATIO(0 이상 1 이하, 미확인 null)입니다. 외부 API의 퍼센트 단위를 입력 조립 시 명시적으로 변환하고, 원천 단위와 금액을 대조합니다. `double`/`float`로 금액을 다루지 않습니다.
3. **테스트 기대값은 `src/test/resources/fixtures/`의 해당 정책 버전 독립 기대값**에서 가져옵니다. 구정책의 25만원 확보금 차감/5만원 신규 적금 등은 역사·예외 검산으로 보존하되 최신 정상 시연의 정답으로 사용하지 않습니다. 구현 결과를 기대값으로 복사하지 않고 새 정책의 기대값은 독립 근거와 버전을 확인합니다. 표에 없는 경우는 테스트에 `// TODO: 기대값 팀 확인 필요`를 남기고 보고합니다.
4. **DB 스키마는 엔티티로 관리합니다.** Flyway는 쓰지 않고 JPA `ddl-auto: update`를 사용합니다. [DB 관리 규칙](docs/erd/DB_RULES.md)을 따르며 참고용 DDL은 자동 실행하지 않습니다. RAG/pgvector는 후속 개선입니다. 금융 계산 기능은 MVP에 포함하고 독립 검산으로 검증합니다. 엔티티의 테이블·컬럼을 바꾸면 `docs/erd/`도 같은 작업에서 함께 고치고, 결과 보고에 "DB 변경"으로 적습니다. 컬럼명 변경·삭제·데이터 변환 등은 자동 갱신만으로 안전하게 처리되지 않으므로 사전 공유와 필요한 변경 SQL·검증을 진행합니다. 공유 DEV/배포 DB 전체 초기화는 금지합니다.
5. **의존성을 추가하지 않습니다.** `build.gradle`에 라이브러리가 필요하다고 판단되면 코드를 쓰지 말고 이유와 함께 제안만 합니다.
6. **비밀값을 코드에 쓰지 않습니다.** DB 비밀번호, JWT 시크릿, API 키는 환경 변수(`${DB_PASSWORD}` 등)로만 참조합니다. `.env`, `application-local.yml`을 읽거나 내용을 출력하지 않습니다.
   - GitHub의 코드·문서·이슈·PR·리뷰에는 내부 Notion/Google Sheets/Google Drive 페이지 URL 또는 공유 링크를 게시하지 않는다. 내부 자료는 작업 시 참고하되 GitHub에서는 자료명·결정 날짜 또는 검증된 저장소 내부 문서/GitHub 참조만 사용한다. 내부 문서에서 GitHub로 연결하는 것은 허용한다. 작성·수정 전 신규 링크를 확인한다.
7. **API 형식을 지킵니다.** 경로는 `/api/v1/...`, JSON은 camelCase, 응답은 공통 형식 `{ success, data, error }`. 기존 API의 요청·응답을 바꾸면 결과 보고에 "API 변경"으로 따로 적습니다(프론트와 공유해야 함).
8. **요청받은 범위만 수정합니다.** 관련 없는 파일의 포맷팅, 이름 변경, 리팩터링을 하지 않습니다.

## DB 설계 참조 규칙

- DB, Entity, Repository, 데이터 관련 DTO/API 및 AI 입력·출력 계약 작업 전 [ERD 관리 README](docs/erd/README.md)에서 최신 승인 버전을 확인하고 해당 ERD.md, DATA_DICTIONARY.md 및 [DB_RULES.md](docs/erd/DB_RULES.md)를 읽습니다. 참고 DDL이 있으면 대조합니다.
- 승인된 기준선이 없거나 문서가 누락되거나 서로 불일치하면 담당자에게 미확인 사항과 영향 범위를 보고합니다. 미확정 테이블·컬럼·제약조건을 임의로 확정하지 않습니다. 이전 설계/아카이브를 현행 구현 기준으로 사용하지 않습니다.
- 초기 설계 확정은 문서 PR로 분리할 수 있습니다. 실제 스키마 변경 이후에는 ERD·데이터 사전·Entity와 관련 코드, 참고 DDL(있는 경우), 변경 이력을 함께 수정합니다. 버전·승인 상태를 임의로 변경하지 않습니다.
- docs/erd의 SQL을 자동 실행 경로에 넣거나 공유 DB를 초기화하지 않습니다.

## AI 내부 계약 참조 규칙

- AI 작업 전 [프롬프트 관리](src/main/resources/prompts/README.md), [AI 계약](docs/ai/CONTRACT_README.md), ERD 및 API 승인 상태를 확인합니다. [v5 성향별 계약](docs/ai/personas-v5/README.md)은 12/04 목표와 현재 실행 계약의 차이를 안내합니다. 12/01 원문 해시 대조 기록은 당시 기준이며 12/04 제공본과 현행 원문·등록표·부록·스키마·검증기는 동일하다고 가정하지 않습니다. 고정 9턴·13회는 현행 목표가 아니며 12/04 확인 기준 실행 코드에 남아 있는 전환 대상입니다. 전환이 확인되기 전에는 기존 실행 제약이 제거됐다고 가정하지 않습니다. #24/#21/#90의 최신 PR과 대상 브랜치의 실제 호출 흐름·원문·등록표·검증기 및 테스트를 조회하여 전환 상태를 확인합니다. #58/#68 통합·보안 검증 및 승인 전 모델 활성화 금지입니다. 내부 AI snake_case, REST camelCase. v3/v4는 이전 이력입니다.
- 미승인 계약 제안은 프롬프트·JSON Schema·형식 테스트와 미확정 사항을 함께 리뷰합니다. 승인 후 실제 호출 구현에서 Java DTO·검증·독립 검산 fixture까지 정합화합니다. 형식 예시는 금융 정답이 아닙니다. AI 원본 응답을 바로 API로 전달하거나 실행 승인으로 간주하지 않습니다. 새 의존성/실제 모델 호출은 별도 승인 범위에서 수행합니다.

## 인프라 연동

- DEV는 대표 Gateway의 동일 출처 /api/v1 라우팅을 통해 WAS:8080에 접근한다. 로컬 개발용 설정을 DEV/PRD에 임의 적용하지 않는다.
- GitHub Actions는 PR 빌드·테스트, 관리자 관리 Jenkins Pipeline은 develop 이미지 빌드·Push·digest 배포를 담당한다. 실제 자동 트리거 및 Pipeline 실행 계약은 인프라 담당자와 확인한다.
- 기존 DB명·계정, 운영 WLP 식별자, Dockerfile/Jenkinsfile 및 배포 스크립트는 호환성을 위해 임의 변경하지 않는다. 변경 필요 시 인프라 담당자와 협의한다.
- 비밀값은 기존 인프라의 승인된 런타임 주입 경로로 WAS에 전달한다. 이미지, 빌드 인자, GitHub 코드, 프론트엔드, 로그에 API 키를 포함하지 않는다. Spring AI 활성화 변수는 PR #38의 계약을 따른다.
- 헬스체크 및 메트릭은 기존 내부 운영 계약을 유지한다. 실제 모델 호출을 헬스체크로 사용하지 않는다.

## 코드 스타일

- 생성자 주입(`@RequiredArgsConstructor`)을 씁니다. 필드 주입(`@Autowired` 필드)은 쓰지 않습니다.
- Controller에는 비즈니스 로직을 두지 않습니다. 검증은 DTO의 Bean Validation으로 합니다.
- 고객 소유 금융정보·설정·분석·계획·승인·실행의 서비스 조회/변경은 검증된 인증 주체의 내부 고객 ID를 사용하고 `findOwnedById`, `findAllOwnedByUserId` 또는 동등한 소유권 조건 조회를 거칩니다. 요청의 고객 ID나 ID만으로 호출하는 기본 `findById`, `findAll`, `deleteById` 등으로 권한을 우회하지 않습니다. 로그인 ID 조회, 공개 상품 마스터, 승인된 내부 배치 등 고객 소유 데이터가 아닌 경로는 용도에 맞게 구분합니다. 타 고객 ID 교체 및 목록 노출·변경 거절을 서비스/API에서 검증합니다.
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
