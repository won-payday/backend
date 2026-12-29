# Backend Case Studies · 기술적 문제 해결 기록

[기술 설계](README.md) · [백엔드 README](../../README.md)

> 2026-12-12 확인. 각 사례는 병합된 코드, 특정 검증 시점의 결과 또는 미해결 조사로 구분합니다. 운영에서 확인하지 않은 증상을 완전히 해결했다고 표현하지 않습니다. 수치·결과는 해당 근거의 범위만 인용합니다.

| ID | 문제 | 핵심 대응 | 근거/상태 |
| --- | --- | --- | --- |
| BE-01 | JPA 생성 스키마와 ERD 차이·복원 비교 실패 | 실제 카탈로그 검사 및 독립 백업 복원 | #69 병합, 격리 검증 |
| BE-02 | 입금액과 남은 월급의 차이 | 급여 귀속 출금, 원금 상한 및 미배분 스냅샷 | #152·#163, 합성 회귀 |
| BE-03 | 중복 실행·응답 유실 시 거래 결과 불명확 | 멱등 키, PENDING 접수, 재검증·원장 | #118 병합, 날짜별 CI |
| BE-04 | LLM 출력·지연·공급자 오류 | ACK·단계별 검증·호출 예산·격리 보고서 | #175/#201 병합, #150 Draft/#243 main |
| BE-05 | 배분 승인 이후 대시보드 500 | 실제 DB·REST 원인 분리 회귀 | #192 병합, 원인 미확정 |
| BE-06 | 전문 CI 검증 비용과 회귀 누락 위험 | 보수적 변경 범위 판정·결과 게이트 | #188 및 CI_SCOPE |
| BE-07 | 다중 WAS 관리자 조회 갱신 | DB 변경 신호·GET 정합 조회 | #221 병합, 운영 통합 별도 |

## BE-01. DB 제약·Seed·백업 복원 검증

**문제.** Entity가 생성한 DB를 설계서와 같다고 가정하면 복합 소유권 참조·조건부 중복 방지·기존 CHECK 변경을 놓칠 수 있다. #69의 이전 CI에서는 pg_dump/pg_restore는 성공했지만 복원 비교 파일의 45번째 줄이 달라 실패했다.

**원인과 판단.** 복원 비교의 정확한 초기 차이는 원래 로그 부족으로 미확정이었다. 제약을 검사하지 않거나 비교를 건너뛰는 대신 실제 PostgreSQL 파서 및 카탈로그의 정의·상태를 대조하도록 했다.

**조치.** 보완 전 Seed 적재 거절 → 제약 보완/재실행 → 유도 오류 전체 롤백 → Seed → 부정 데이터 삽입 거절 → JPA 조회 → 별도 DB 복원 후 해시·컬럼·제약·인덱스·시퀀스 대조. 기존 데이터에 자동 덮어쓰기 금지.

**검증.** #69의 ab0a94d/725644c/550d63e에서 CI 5종 통과 기록. 725644c 작성자 로컬 보고는 당시 39개 테이블·515행, 부정 데이터 18건 거절, 일반 45건+통합 5건, 백업/복원 일치(임시 Gradle/포트 조건)였다. 이 수치는 초기 기준이며 이후 스키마의 실제 수치가 아니다.

**재발 방지.** 명시적 변경 SQL·격리 검증·실제 DB 적용 승인. 제약 이름뿐 아니라 정의·FK 동작·부분 인덱스 조건을 확인한다. 운영 복원 성공과 업무 정합성은 별도 검증한다.

근거: [PR #69](https://github.com/won-payday/backend/pull/69) · [DB 검증](../erd/v2.1/DB_REVIEW_WORKFLOW.md) · [JPA CI](../../.github/workflows/jpa-review.yml).

## BE-02. 이미 일부 사용한 급여의 배분 가능액

**문제.** 기존 계좌 잔액이나 급여 총입금액만으로 재원을 판단하면 실제 남은 월급보다 많이 배분할 수 있다.

**조치.** 12/07 합의에 따라 급여 귀속 출금과 검증된 환급만 잔여 급여에 반영하고, 현재 잔액 및 출금 가능액까지 제한한다. 선택 원금과 미배분액을 분리해 최종 계획에도 보존한다. 다른 입금이나 과거 자산을 현재 급여로 합치지 않는다.

| P01 | 이전 입금 기준 | 승인된 잔여 급여 기준 |
| --- | ---: | ---: |
| 입금액 | 3,200,000 | 3,200,000 |
| 급여 사용액 반영 | 미반영 | 100,000 |
| 최대 선택 원금 | 3,200,000 | 3,100,000 |
| 필수액 | 2,050,000 | 2,050,000 |
| 전액 선택 시 추가 배분 | 1,150,000 | 1,050,000 |

**검증.** 신규 독립 fixture와 #163의 P01~P05 원천·HTTP 및 부분 원금 회귀. head ad68977의 [JPA Seed](https://github.com/won-payday/backend/actions/runs/47844257308)와 [날짜별 검사](https://github.com/won-payday/backend/actions/runs/47844257188)는 성공했다. 실제 고객 데이터나 모든 운영 날짜를 검증한 결과는 아니다.

**재발 방지.** API-13과 분석·수정 검산의 한도 계산을 동일 경로로 유지하고 원금 일부 선택/미배분 재조회, 확인 불가 vs 0, 차감·환급 경계를 테스트한다.

근거: [Issue #152](https://github.com/won-payday/backend/issues/152) · [정책 변경 기록](../api/SALARY_REMAINING_REVIEW.md) · [독립 기대값](../../src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json) · [#163](https://github.com/won-payday/backend/pull/163).

## BE-03. 거래 응답 유실 및 중복 요청

**문제/위험.** 거래 실행 중 통신이 끊기거나 같은 요청이 반복되면 클라이언트가 결과를 알지 못할 수 있다. 신규 실행으로 재시도하면 중복 출금 위험이 생긴다.

**조치.** 승인 버전·소유권·일회용 확인값·요청 지문을 검증한다. TX1에서 확인값 소비와 접수 PENDING을 커밋하고 TX2에서 행 잠금·모의 은행 출금 및 대상 기관 거래·잔액·원장을 원자적으로 반영한다. 금융 오류는 롤백 후 별도 상태로 기록하고 커밋 결과 불명확 시 자동 재실행하지 않는다. FE는 반환된 ID를 GET으로 조회하고 같은 키를 사용한다.

**검증.** #118의 c8145c8 날짜별 12/07·08·10 CI 성공 기록은 실제 격리 DB에서 모의 증권 입금, 롤백·멱등·중단 복구 및 동시 요청을 다룬다. 실제 금융기관 또는 외부 기관의 부분 성공 보장은 아니다.

**재현 및 확인 포인트.** 유효 실행 1회 접수(202) → 같은 키·같은 본문 재전송(200 및 같은 ID) → 본문 변경 시 409 → 다른 키의 동일 PENDING 항목은 409와 본인 실행 ID. 테스트 DB의 대상기관 쓰기 실패 시 성공 처리·잔액 차감·원장 기록이 함께 롤백되는지 확인한다. 접수 PENDING 증빙은 별도 TX에 남으며 결과 미확정은 GET으로 조회한다. [멱등성·트랜잭션 상세](README.md#멱등성-응답을-잃은-실행-요청) 및 [날짜별 통합 테스트](../../src/test/java/com/won/payday/mydata/DemoDatePostgresIntegrationTest.java) 참고.

**재발 방지.** PENDING/UNKNOWN을 단순 실패로 처리하지 않는다. 성공 흔적 검증 및 기존 실행 상태를 우선하고 KEEP 실행 차단과 타 고객 데이터 보존을 테스트한다.

근거: [PR #118](https://github.com/won-payday/backend/pull/118) · [날짜별 CI](https://github.com/won-payday/backend/actions/runs/47631307957) · [실행 계약](../api/EXECUTION_IMPLEMENTATION.md).

## BE-04. AI 출력 불안정·지연·실호출 검증

**문제.** 금융 사실을 모델 출력에 의존하거나, 큰 자료를 재출력하게 하면 구조 오류와 불필요한 출력 부담이 발생한다. #175의 실제 Gemini 검증에서는 11/25 READY 및 6쌍 의견까지 도달했지만 모델 채택 11/12·서버 대체 1회, 적격 변경 조합 없음으로 전체 FAIL/실행 NOT_RUN이 보고됐다. 후속 PREPARE의 HTTP 503 실패도 보고됐다.

**조치.** 서버 원본 FACT_PACK과 경량 ACK, 역할별 구조화 응답, Java 검산, 체크포인트와 제한된 교정으로 분리한다. 승인된 실모델 하네스는 단계별 결과 및 오류를 기록하고 READY/원안 실행/합성 비교/FULL을 독립 평가한다. 발표 호출에는 승인·누적 한도 제어를 추가했다(#201; 운영 설정과 후속 리뷰는 별도).

| 결과 기록 | 확인 범위 | 판정 한계 |
| --- | --- | --- |
| #175, 97c21ef/9a3668c | 사용자 로컬 Gemini의 부분 성공·503 | 전체 성공 아님 |
| #150, 9217498 | 12/10 로컬 GPT-5.4-mini P01 READY 약 42초, 호출 상한 20 | 실제 호출 수 20회로 단정하지 않음, FULL/SECURITY/DEV 별도 |
| #243, main 백포트 | Gradle 617 tests, skipped 114 통과 보고 | 이 SHA 실모델 호출 없음 |

**재발 방지.** 원본 모델 출력 또는 임의 대체 문구를 검산 성공으로 간주하지 않고, 승인된 모델·자료·예산·검증 SHA를 기록한다. 실제 발언·후속 의견 실패는 FAIL/NOT_RUN을 유지한다. ACK의 개선 효과는 동일 조건 재계측 전 전체 분석 성능으로 확대하지 않는다.

근거: [호출 계약](../ai/personas-v5/ORCHESTRATION.md) · [#175](https://github.com/won-payday/backend/pull/175) · [#201](https://github.com/won-payday/backend/pull/201) · [#150](https://github.com/won-payday/backend/pull/150) · [#243](https://github.com/won-payday/backend/pull/243).

## BE-05. 배분 승인 이후 대시보드 500 (원인 조사)

**증상.** #150 실제 AI 경로에서 대시보드 500이 관측되었다. 테스트 리포트 OOM도 있었지만 둘의 직접 인과관계는 확정되지 않았다.

**조치.** AI/HTML 보고서와 분리한 실제 PostgreSQL/REST 회귀를 #192에서 추가. 역사 P01 및 12/06~12/10 원안 적용 → 승인 → 같은 키 재전송 → KEEP 차단 → 대시보드 재조회, 생활비·pending·거래/실행 불변을 검사했다.

**검증.** head 07cc291 일반 CI·전문 검사 6종·게이트·PR 검사 성공. PR 기록상 MockMydataPostgresIntegrationTest 44건 및 5개 날짜 matrix 통과. 고정 Seed·합성 원안 경로에서 500이 재현되지 않았다. 실제 모델 후보, 장시간 worker, DEV의 원인은 여전히 미확정이다.

**대표 회귀 코드.** [MockMydataPostgresIntegrationTest](../../src/test/java/com/won/payday/mydata/MockMydataPostgresIntegrationTest.java)와 [날짜별 통합 테스트](../../src/test/java/com/won/payday/mydata/DemoDatePostgresIntegrationTest.java)에서 합성 데이터의 적용, 승인, 실행 확인 및 GET 조회를 연결한다. #192의 PR 변경과 CI 시점에서 검증한 결과이며 이번 문서 변경에서 재실행하지 않았다.

**후속 진단.** 동일 빌드/데이터/요청 상태에서 비식별 예외 스택과 HTTP/DB/메모리 관측을 대조하고, OOM을 원인으로 선언하기 전 재현한다. 회귀만 추가한 PR을 운영 장애 해결로 닫지 않는다.

근거: [Issue #191](https://github.com/won-payday/backend/issues/191) · [PR #192](https://github.com/won-payday/backend/pull/192) · [전문 검사](https://github.com/won-payday/backend/actions/runs/48014248992) · [일반 CI](https://github.com/won-payday/backend/actions/runs/48014249123).

## BE-06. CI 실행 범위 최적화

**문제.** 모든 작은 변경에 모든 전문 검사를 실행하면 피드백 지연이 커지고, 반대로 무분별한 skip은 금융 회귀를 놓친다.

**조치.** 변경 영향별 allowlist 및 전문 결과 게이트를 둔다. 명시된 사람용 문서, 읽기 전용 조회, 가입/금융 서비스 수정과 달리 Entity/Repository/공통/금융 원천·fixture/새 파일·삭제·rename·미분류는 전체 검사한다. diff 판단 실패도 전체 경로로 간다. 선택 job의 성공과 제외 job의 skip을 결과 게이트에서 확인한다.

**검증.** #192의 CI 성공 사례와 [CI_SCOPE](../ci/CI_SCOPE.md)를 참고한다. 이번 문서 변경에서 시간 절감률 또는 실제 비용을 측정하지 않았다.

**재발 방지.** 브랜치 보호 필수 체크 이름, 변경 범위 분류, 배포 후보 전체 검증 및 verification-only의 배포 산출물 중복 업로드 방지를 확인한다.

근거: [Issue #188](https://github.com/won-payday/backend/issues/188) · [CI 실행 범위](../ci/CI_SCOPE.md).

## BE-07. 관리자 실시간 조회의 다중 WAS 정합성

**문제/위험.** 빈번한 전체 조회 또는 한 WAS의 메모리만 쓰는 신호는 다른 WAS의 커밋을 놓치거나 조회 부하를 높일 수 있다.

**조치.** DB 전용 LISTEN/NOTIFY 연결, 트랜잭션 afterCommit, 제한된 연결·coalesce 및 정합 조회로 변경 알림만 전달한다. FE는 인증된 GET을 데이터 원본으로 쓰고 장애 시 polling을 유지한다. Redis나 별도 DB 테이블을 추가하지 않았다(#221).

**검증.** #221의 3a648bb [빌드·테스트](https://github.com/won-payday/backend/actions/runs/48250720002) 성공 및 PR의 격리 listener/MockMvc 검증 기록. 실제 두 WAS/HTTPS/Gateway와 300명 비교 부하는 별도다. 접속 ONLINE은 관측된 세션 상태이며 실제 사람 수가 아니다.

근거: [PR #221](https://github.com/won-payday/backend/pull/221) · [FE #295](https://github.com/won-payday/frontend/pull/295) · [Infra #33](https://github.com/won-payday/infra/pull/33) · [구현/설계 이력](../api/ADMIN_REALTIME_DESIGN.md).

---

새 사례는 **증상 → 확정/가설 → 재현 조건 → 조치 → 대상 SHA·검증 결과 → 한계와 후속 조치** 순서로 추가한다. 실제 비밀값·고객 자료·원본 AI 입출력은 첨부하지 않는다.
