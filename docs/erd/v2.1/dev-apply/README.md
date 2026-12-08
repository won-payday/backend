# #70 DEV DB 적용·백업·복구 운영 가이드

> 2026-12-07 준비 기준: #131/#133 병합 develop `9b30b27456e83ad7b5b4494a44af22ee388ebe5a`. 12/07 서버 중지·12/08 가동 예정(담당자 전달). 문서·격리 검증만 완료하며 최종 배포 SHA는 #129 병합 및 추가 변경 여부 확인 후 다시 확정한다. 실제 DEV 접속, 변경, 배포, 실제 모델 호출은 미수행. 기존 합성 DEV wlp 사용에 대한 인프라 동의와 데이터 교체 승인은 별개다. 공유 DB 전체 초기화 금지 원칙을 우회하지 않는다.

## 12/08 촬영 당일 빠른 체크리스트

아래는 실행 순서 요약이다. 각 단계의 상세 가드(§1~7)를 모두 충족해야 하며, 한 항목이라도 실패/미확인이면 다음 단계로 넘어가지 않는다.

- [ ] **배포 전 필수:** 서버 가동/자동 배포 전에 frontend#68/FE PR #70의 실제 수동 진입·자동 배너 연동과 호환 FE·BE 이미지 쌍, 배포 순서 확인. 호환 FE 미준비/미배포 또는 미검증이면 신규 BE 단독 배포·서비스 노출 보류 (§2).
- [ ] **#141 배포/롤백 전 필수:** 분석 시작·답변·수정·의견 요청을 중단하고 진행 중 작업을 종료/드레인한다. 구·신 WAS 혼용 및 이전 세션의 재개를 방지한다. 승인된 초기 archive 복원 시 `analysis_session` 0건을 확인하고 신규 WAS 검증 전 요청 유입 금지 (§2).
- [ ] 사전: 승인된 필수 PR 병합 → 시연 대상 develop SHA 기록 → 같은 SHA의 두 수동 CI/archive 검증 및 Jenkins 배포 버전 확인 → 이미지 SHA/digest 대조 (§2). 추가 병합으로 SHA가 변경되면 최신 대상 기준 재검증.
- [ ] 팀·Infra: 표준/P02 전용 선택, DB 교체 범위, 실제 모델 및 운영자 사용·종료 책임자 확인 (§2, §6~7).
- [ ] Jenkins 실행·대기 작업 없음 및 DB 작업 중 재배포/자동 기동 없음 확인(필요 시에만 일시 보류); FE 요청 및 모든 WAS/배치/외부 쓰기 중지, 활성 작업권·미해결 실행 확인 (§1, §4).
- [ ] 읽기 전용 inventory → 독립 대상·역할/권한·공간·기존 데이터 확인 (§3).
- [ ] 기존 전체 dump(owner/ACL 포함) → 체크섬·TOC → 별도 신규 DB 복원 → 동일 스크립트 fingerprint 및 별도 DB 설정/권한 대조 (§4).
- [ ] 승인된 자료만 적용 → 초기 check/해당 variant verify → 계정 활성화 1회 및 기존 인증 폐기 확인 (§5~6).
- [ ] 승인 digest로 WAS 기동/health → 당일 06:00 이후 P01 수동 배분·실제 AI·실행 스모크 → 선택 시 P02 신규 입금/자동 배너 (§7).
- [ ] 촬영 종료: 모의 입금 OFF·전용 키 폐기, 계정 비활성화 및 이전 JWT 차단, 필요한 AI 종료/이력 보존 → 팀과 재개 승인 및 필요한 경우 일시 보류한 배포 재개 (§7).

## 1. 실행 판단 및 담당

| 단계 | 담당 | 통과 조건 |
| --- | --- | --- |
| 배포 선행 조건 | BE + FE + Infra | #131 동작 계약의 FE 호환 검증, 신규/이전 이미지 쌍 및 배포·복구 순서 승인. 미충족 시 신규 BE 단독 배포 금지 |
| 자료 확보 | BE | 실제 배포 대상 Git SHA와 이미지 digest, 같은 SHA의 날짜별 CI, ZIP/dump 검증 |
| 대상 조사 | BE + Infra | 승인된 DEV 연결·독립 cluster ID/DB OID·Primary·역할·권한·합성 데이터 범위·확장·공간 |
| 작업 중지 | Infra + BE | FE/외부 테스트 중단 공지, Jenkins 실행/대기 및 작업 중 자동 기동 없음 확인(필요 시 일시 보류), 모든 WAS·배치·청소·외부 쓰기 중지, 활성 작업권/미해결 실행 및 준비 트랜잭션 확인 |
| 보존 | Infra/승인된 DB 관리자 + BE | 전체 기존 백업, 해시/TOC, 별도 격리 복원, fingerprint 및 별도 DB 설정/권한/서비스 대조 |
| 적용 | 승인된 DB 관리자 + BE | 실제 기존 상태별 변경 SQL/교체 범위 및 방법 승인, 복원 역할·객체별 소유권/ACL 검증, 실패 복구 계획 |
| 검증·재개 | BE + Infra + FE | 초기 verify, 계정 수명/폐기 승인 후 활성화, 당일 06:00 KST 이후 실제 API/FE 및 승인 모델 검증 |

하나라도 미확인/실패하면 중단. 대상 정보·비밀값·실제 백업과 운영 출력은 승인된 접근 제한 저장소에만 보관하며 Git/CI artifact/채팅에 올리지 않는다. 서버를 기동하거나 배포를 실행하는 권한은 인프라 담당자가 확인한다.

## 2. 날짜별 초기 archive와 검증 자료

> **#185 버전 분리:** [초기 archive 버전 및 재사용](../../../seed/v2.1/demo-date/ARCHIVE_VERSIONING.md)의 팀 승인 및 실제 호환성 workflow PASS가 확보된 날짜/variant는 동일 SHA 생성 대신 원래 생성 SHA + 데이터 지문 + 대상 SHA 복원/회귀 증빙을 허용한다. 아래 기존 동일 SHA 절차는 새 생성 또는 스키마/원천 변경·호환 미검증 시의 기본 경로로 보존한다. 이미지 SHA/digest·실제 운영 DB/권한/세션 검증 및 백업/승인 조건은 그대로 유지한다.

### 이전 검증 이력 (최종 배포용 아님)

기준: develop e274b9b의 [CI](https://github.com/won-payday/backend/actions/runs/47672739978), [동일 SHA 수동 날짜별 CI](https://github.com/won-payday/backend/actions/runs/47672906154). 다음 archive는 과거의 표준 비활성 초기 합성 데이터(24 상품 + 527 고객 관련 행 = 551행), 실제 사용 이력이 아님. #131/#133 병합 이전 자료이므로 12/08 최종 배포용으로 그대로 사용하지 않는다. 두 날짜별 workflow의 artifact 보관 설정은 14일이다. GitHub 링크는 영구 보존 증거가 아니다. BE 담당자는 Infra와 합의한 접근 제한 저장소를 정하고, 만료 전 필요한 ZIP·내부 dump/COMMIT_SHA/SHA256SUMS/TOC 및 검증 기록을 보존한다. 권장 분류는 `historical/e274b9b/<date>/`와 `initial/<full-deploy-sha>/<variant>/<date>/`이며 실제 저장 위치·접근권한·담당자·보존기한은 별도 비공개 기록에서 확정한다. 사용 이력 dump는 초기 합성 자료와 별도 경로로 보관하고 GitHub/CI artifact에 업로드하지 않는다. 아직 실제 보존 위치 확정 또는 복사를 완료한 것으로 간주하지 않는다.

| 날짜(KST) | artifact | 용도 |
| --- | --- | --- |
| 12/06 | [15997068851](https://github.com/won-payday/backend/actions/runs/47672906154/artifacts/15997068851) | 과거 재현만 |
| 12/07 | [15997956154](https://github.com/won-payday/backend/actions/runs/47672906154/artifacts/15997956154) | 당일 초기 |
| 12/08 | [15997292751](https://github.com/won-payday/backend/actions/runs/47672906154/artifacts/15997292751) | 당일 초기 |
| 12/09 | [15997467311](https://github.com/won-payday/backend/actions/runs/47672906154/artifacts/15997467311) | 당일 초기 |
| 12/10 | [15996898792](https://github.com/won-payday/backend/actions/runs/47672906154/artifacts/15996898792) | 당일 초기 |

### 최종 배포 자료 선정 및 확보 (12/08 우선)

| 초기 자료 종류 | 수동 workflow (develop) | archive (12/08) | 초기 상태/용도 |
| --- | --- | --- | --- |
| 표준 | [Demo date seed verification](https://github.com/won-payday/backend/actions/workflows/demo-date-review.yml) | `payday-demo-2026-12-08` | 551행, 은행 거래 106건, 당일 급여 5건. P01 기존 급여 수동 배분; P02 신규 입금 전 시연 불가 |
| P02 입금 전 전용 | [Pre-credit payroll demo verification](https://github.com/won-payday/backend/actions/workflows/pre-credit-review.yml) | `payday-pre-credit-p02-2026-12-08` | 550행(24+526), 은행 거래 105건, 당일 급여 4건. P01 기존 급여는 그대로, P02만 미입금 상태. 두 흐름을 같은 자료로 시연하는 후보 |

- 추천: 두 시나리오를 모두 촬영하기로 확정하면 P02 입금 전 전용 자료 하나를 사용한다. P02 입금 전 잔액/출금가능액 4,700,000원, 은행 거래 증빙 BANK-004 21건, 과거 급여 3건. 최초 설정 뒤 신규 2,800,000원 입금하면 7,500,000원/22건/전체 은행 거래 106건. P01(기존 월급 3,200,000원)은 그대로 유지. P03은 일반화 격리 검증 사례이며 DEV artifact가 아니다. [전용 자료 계약](../../../seed/v2.1/demo-date/PRE_CREDIT_P02.md) 참고. 표준 자료는 대체 촬영 후보이며 같은 자료에 모의 신규 입금을 다시 주입하지 않는다.
- 자료 선택은 촬영 전 팀·Infra와 확정한다. P01 기존 월급 배분만 촬영한다면 표준 자료로 충분하며 신규 입금 기능은 OFF 유지. 두 흐름 모두 촬영한다면 P02 전용 하나를 선택하되 won-payday/frontend#68 및 FE PR #70의 수동 진입/자동 배너 연동, won-payday/infra#27의 전용 토큰·관리 경로 제한, 실제 운영자 호출 담당을 사전 확정한다. 자료 선택은 DB 교체 범위 승인과 연결하며 기존 wlp 사용 동의만으로 교체를 허용하지 않는다.

### 배포 전 필수 확인: #131 FE·BE 호환성

- #131/#133은 이미 develop에 병합되었다. 새 BE의 API-24는 기존 급여를 `availableSalaryId`(수동), 최초 설정 완료 후 실제 신규 입금만 `currentSalaryId`(자동 배너)로 반환한다. 구 FE에서 신규 BE를 단독 배포하면 기존 급여 진입이 막힐 수 있다. [#131 배포·롤백 계약](../../../api/FRONTEND_GUIDE.md)과 [PR #131](https://github.com/won-payday/backend/pull/131)을 우선한다. 이 조건은 P01만 촬영해도 필요하다.
- 12/07 조회 기준 [FE PR #70](https://github.com/won-payday/frontend/pull/70)은 미머지(384079d)이며 [대시보드 코드](https://github.com/won-payday/frontend/blob/384079dd3411542d8268fe45efab1839670a1f74/src/features/dashboard/DashboardPage.tsx#L45-L56)는 `currentSalaryId`만 사용한다. FE develop도 동일 의미의 로직이 남아 있다. [frontend#68](https://github.com/won-payday/frontend/issues/68)의 수동 진입/API-13 자격 및 양수 한도, 신규 급여 자동 배너/이전 계획이 있어도 polling, 중복 진입 방지 및 구 응답 호환 검증을 실제 대상 FE에 반영해야 한다. PR 머지 여부만으로 호환성을 인정하지 않는다.
- **12/08 서버 가동 또는 Jenkins 자동 배포 전** Infra와 FE 담당자가 위 조건을 충족하는 FE의 정확한 SHA/digest·테스트 결과 및 BE와의 배포 순서를 확인한다. 호환 FE가 배포되지 않았고 검증된 동반 배포 경로도 없거나 확인 불가하면 신규 BE 자동 배포/기동을 일시 보류한다. 서버 전체 또는 Jenkins 설정을 일괄 비활성화할 필요는 없지만, 가동 시 대기 Job/자동 감지로 신규 BE가 먼저 올라가지 않도록 필요한 보류 방법을 Infra가 확인해야 한다. 이미 비호환 쌍이 기동되었다면 요청 유입을 제한하고 합의한 호환 쌍으로 복구/전환한다.
- 호환 FE를 먼저 배포하는 경로도 구 BE와의 호환 검증이 선행되어야 한다. 그렇지 않으면 요청 유입을 중단한 상태에서 검증된 새 FE·BE 쌍을 함께 전환하고 검증 후에만 고객 요청을 재개한다. 이전/신규 FE·BE 이미지 digest 쌍, DB/세션 호환성, 복구 책임 및 순서를 배포 전에 기록한다. 구 BE 호환 검증·승인 없는 BE 단독 롤백, DB 임의 초기화 및 거래 시각 조작 금지. 실제 FE 수정/배포·Jenkins 설정 상태는 미확인이다.

### 배포 전 필수 확인: #141 임시 분석 세션 호환성

- #141/PR #142는 `analysis_session.session_data.aliases.liveQuoteDeadlines` 내부 JSON 증빙을 추가한다. 물리 스키마/금융 원천 변경은 없으나 이전 WAS가 새 형식을 안전하게 읽는다는 보장은 없다. [저장 계약](../STORAGE_CONTRACT.md)의 배포·롤백 가드를 적용한다. 기존 견적 가명만 있던 구 세션은 신 WAS에서 재분석이 필요할 수 있다.
- 서버가 가동 중이면 자동 배포를 유발하는 병합 전에 요청 유입(분석 시작/답변/수정/의견 및 기타 쓰기)을 제한하고 모든 WAS의 진행 중 작업이 종료되었는지 확인한다. 미종료/미확인 상태에서는 배포를 필요한 동안만 보류한다. 구 WAS의 모든 작업과 인스턴스가 종료된 이후 호환되는 단일 BE 빌드로 전환한다. 새 WAS와 구 WAS의 동시 요청 처리 금지.
- 기존 DB 유지/롤백 시 이전 계약의 임시 세션이 재개 불가함을 실제 TTL 만료 또는 승인된 보존·무효화 절차로 확인한다. 분석/수정/의견 각각의 활성 작업 및 미해결 금융 실행을 확인하고, 만료되지 않은 세션을 임의 삭제하지 않는다. 이전 이력 archive 복구에도 같은 조건을 적용한다.
- 12/08 승인된 초기 archive를 사용하는 경우에는 기존 이력 백업·격리 복원·교체 승인 후 새 DB의 `analysis_session`이 0건임을 읽기 전용 확인하면 이전 분석 세션의 JSON 호환 위험을 피할 수 있다. 복원 예정이라는 이유로 구 DB에서의 먼저 기동/요청 유입을 허용하지 않는다. 현재 서버 중지 상태는 이전 담당자 전달 기준이며 실제 확인은 가동 전에 수행한다. 신규 WAS health 및 호환 FE 스모크 검증과 재개 승인 후 요청을 허용한다. 실제 배포/복원/세션 상태 확인은 아직 수행하지 않았다.

### #152 배포 선행 게이트 — PR #153 (12/07 리뷰)

- DB 변경: `allocation_plan.unallocated_amount` nullable BIGINT 및 CHECK 1조건 추가(39테이블/642컬럼, 논리 CHECK 225조건). 기존 39/641 DB 또는 구 archive에서는 새 Entity의 스키마 검증(`validate`)이 누락 컬럼 때문에 실패할 수 있다. 실제 DEV 설정/DB는 서버 조사 전 미확인이다. validate를 update로 바꾸어 우회하거나 자동 DDL에 의존하지 않는다.
- **자동 배포 유지가 기본(담당자 재확인)**: Jenkins 설정, Compose, Hibernate validate, 기존 배포 스크립트 및 브랜치 설정을 바꾸지 않는다. 머지 전 현재 DB 버전과 새 WAS 기동 시점의 순서를 확인한다. DB를 먼저 준비할 수 있으면 정상 CI·리뷰 후 기존 방식대로 머지/배포한다. 서버가 중지되어 있다면 실제 재가동·대기 Job 순서를 확인하며 중지 상태 자체만으로 안전을 가정하지 않는다. DB 작업/촬영 중 재기동이 없고 기존 #141/FE 호환성 조건을 만족하면 별도 배포 보류가 필요 없다. 순서를 보장할 수 없는 경우에만 해당 배포 또는 머지 시점을 최소 범위로 조정한다.
- **기존 DB 유지(최소 변경 경로):** #70의 승인·대상 식별·백업·격리 복원 검증 및 쓰기 중지 후 [변경 SQL](../../changes/20261207_plan_unallocated.sql)로 nullable 컬럼과 CHECK만 먼저 적용·검증한다. 기존 행/NULL을 보존한다. 기존 WAS/FE 호환성을 확인한 뒤 정상 머지 및 자동 배포. 새 WAS 기동 전 스키마·권한·세션/FE 확인을 마친다. 이미 39/642 및 정확한 신규 CHECK라면 재변경하지 않는다. 사용 이력이 있는 DB에는 초기 Seed verify를 적용하지 않는다.
- **예정된 촬영용 archive 복원 경로:** 기존 #70의 12/08 archive 교체가 승인된 경우, 정상 개발/머지 및 최종 SHA 기준 표준·입금 전 workflow 검증(각 5/5, 운영 artifact 9개)을 유지한다. 이전 DB 백업·격리 복원·승인 및 쓰기 중지 후 동일 최종 SHA의 archive를 복원하여 39/642·225조건, 권한/초기 세션 0건을 확인한다. 새 WAS가 먼저 기동하지 않도록 기존 운영 절차에서 순서만 맞추며, 이 순서를 보장할 수 없으면 위의 사전 SQL 적용 경로 또는 필요한 시점 조정을 선택한다. 복원할 DB에 이미 가입자나 사용 이력이 있다면 임의 초기화하지 않는다. 새 WAS/호환 FE의 digest 확인·health·실제 스모크와 요청 재개 승인 후 촬영한다. SQL과 archive 복원은 해당 시점의 DB에 새 스키마를 준비하는 대안이며 불필요한 중복 적용 금지.
- 실패 시 배포/요청 차단 유지, 이전 DB 백업 및 검증된 호환 FE/BE digest 쌍으로 별도 승인 복구. 구 archive를 새 WAS에 바로 연결하지 않는다. 실제 Jenkins 보류/DB 변경/배포는 이 문서 작성으로 수행되거나 승인되지 않는다.

### 시연 대상 커밋 확인 → archive 생성·배포 버전 대조

1. 현재 남은 필수 PR은 최신 CI·팀원 승인 후 담당자가 병합한다. #129는 이미 병합되었으며 #125는 #126으로 대체되어 종료된 중복 PR이다. 무관한 작업까지 병합할 필요는 없다. **기존 Jenkins 자동 배포 설정을 유지하는 것이 기본**이다. 단, 앞의 FE·BE 호환성 및 #141 세션/작업권 및 위 #152 DB 변경 배포 선행 조건이 충족되어야 하며 서버 기동/병합으로 새 WAS가 실행되기 전에 기존 DB의 스키마·권한 및 실제 Hibernate validate 설정과 호환성을 확인한다. FE 미준비/미검증이면 BE 단독 배포를 보류한다. 아직 확인할 수 없거나 선행 SQL이 필요한 경우 Infra와 기동·배포 순서를 조율하고 필요한 동안만 배포를 보류한다. 확인되지 않은 DB에 자동 스키마 변경 또는 업무 쓰기가 발생하도록 두지 않는다.
2. 시연에 사용할 실제 develop의 전체 40자 SHA를 기록한다. 개발 및 PR 병합은 팀 규칙에 따라 정상 진행한다. 촬영 직전 변경은 영향·검증 시간과 배포 순서를 팀·Infra와 조율한다. 별도의 일괄 병합 제한을 전제하지 않는다.
3. GitHub Actions에서 표준 및 입금 전 workflow의 Run workflow → develop을 각각 실행한다. 두 run의 head SHA와 archive 내부 COMMIT_SHA(tested_commit/pr_head)가 기록한 SHA와 동일해야 한다. 표준 5/5(12/06~10), 입금 전 5/5(P02 12/07~10 네 건 + P03 12/07 일반화 검증 한 건)를 확인한다. 업로드는 표준 5개와 P02 전용 4개, 총 9개가 정상이다. P03은 workflow에서 upload 조건으로 제외하므로 다섯 번째 전용 artifact를 요구하거나 운영에 사용하지 않는다. PR 후보 artifact는 최종 배포용이 아니다. 각 자료의 ZIP/dump/manifest/TOC 및 필요한 격리 복원 검증을 완료한다.
4. 기존 Jenkins 자동 배포가 완료되면 해당 Job의 checkout SHA와 실제 WAS 이미지 digest를 기록하고 §2의 archive SHA와 대조한다. 두 workflow와 Jenkins 빌드가 같은 SHA이고 새 WAS 배포·기동이 분리·통제되는 경우에만 병행해도 된다. #152는 새 스키마를 사전 SQL로 적용했거나 승인된 신규 archive 복원·검증을 마친 상태여야 새 WAS를 기동할 수 있다. 스키마 및 세션 호환 준비가 완료되어 있다면 기존 Jenkins 빌드·배포와 archive 생성은 같은 SHA에서 병행 가능하다. FE·BE 배포 선행 조건, #141 구·신 WAS 전환 조건과 DB 호환성이 모두 확인된 경우에만 기존 자동 배포를 유지한다. DB 작업 및 촬영을 시작하기 전에 Jenkins 실행/대기 작업이 모두 종료되고, 각각의 작업 시간 중 새 배포·WAS 재기동이 발생하지 않는지 Infra와 확인한다. 보장할 수 없거나 배포가 남아 있으면 필요한 동안만 승인된 방법으로 배포를 일시 보류한다. 통제가 확인되지 않으면 DB 작업/촬영을 시작하지 않는다. Jenkins 설정·브랜치 보호를 일괄 변경하지 않는다. 사전에 승인·검증한 FE·BE SHA/digest 쌍을 적용·스모크 단계에서 재확인한다.
5. 자료 생성 후 시연 대상 develop SHA가 변경되면 기존 자료는 원래 생성 SHA의 기록으로 보존한다. #185 승인 및 대상 SHA의 원천 지문·복원/회귀 증빙이 일치하는 경우 필요한 날짜/variant만 재사용 가능하며, 그렇지 않으면 새 대상 SHA로 두 생성 workflow/archive를 다시 확인한다. Jenkins 빌드/digest는 언제나 실제 대상 SHA로 확인한다. DB 교체 또는 촬영 도중 새 커밋이 생겨도 진행 중인 작업에 새 이미지/자료를 즉시 적용하지 않는다. 팀·Infra와 안전한 종료 또는 재검증·재개 시점을 조율한다. 서로 다른 SHA의 자료를 섞거나 이전 digest를 새 SHA로 간주하지 않는다. 필요한 경우 일시 보류한 배포는 작업 종료 및 재개 승인 후 재개한다.

비공개 운영 기록에 시연 대상 SHA, 변경·배포 일정 조율 및 필요한 배포 보류/재개 기록, 두 run ID와 결과(각 5/5), 9개 artifact 이름·ID·SHA-256·만료/보존 위치, Jenkins 빌드 번호 및 digest, 선택 variant/날짜·승인·이전/신규 호환 FE·BE SHA/digest 쌍·배포 전 호환성 증거·운영자 담당을 남긴다. 실제 시연 대상 버전 및 배포/DB 작업 시간은 아직 확정되지 않았다.
- 전용 archive 내부 `COMMIT_SHA`의 tested_commit/pr_head는 수동 develop 실행 SHA와 같아야 하며 variant=pre-credit-p02여야 한다. `SHA256SUMS`는 dump뿐 아니라 `pending_deposit.json`도 포함한다. 해당 JSON을 배포 SHA의 `src/main/resources/mock/payroll/pending-deposits.json`에서 persona=P02/date=2026-12-08/defaultForDate=true인 정확히 한 항목과 구조·값 전체 대조한다. depositRef, 날짜, 원천 기준시각, 계좌, 금액, 잔액, 거래/증빙 참조가 다르면 중단. 12/08 전용과 표준을 동일 이름으로 바꾸거나 혼합하지 않는다.
- 최종 배포 전 동일 SHA의 12/08 전용 ZIP/dump/manifest/TOC를 확보한다. **초기 자료 검증 전용**으로 별도 로컬 격리 PostgreSQL 17 인스턴스(예: 일회용 컨테이너)에 빈 DB `payday_seed_review`를 준비한다. `dev_seed_v21.py --mode review`와 `verify_demo_date_finance.py`는 모두 `PGDATABASE=payday_seed_review`, `PGHOST=127.0.0.1` 또는 `localhost`만 허용한다. 다른 DB 이름, 원격 호스트 및 `::1`은 이 검증 경로에서 거절된다. §4의 기존 DEV 이력 백업 복원용 별도 DB에는 이 초기 자료 검증 조건을 적용하지 않는다.
- 격리 검증 전용 터미널에서 실제 로컬 인스턴스의 `PGHOST=127.0.0.1`, `PGDATABASE=payday_seed_review`, `PGPORT`(격리 인스턴스의 실제 포트), `PGUSER`(격리 검증 역할)를 모두 설정한다. PowerShell은 `$env:PGHOST = '127.0.0.1'` 형식, Linux는 `export PGHOST=127.0.0.1` 형식으로 네 값을 각각 설정한다. 승인된 비대화형 인증(`PGPASSFILE` 등)을 사용하고 `PGSERVICE`/`PGSERVICEFILE`/`PGHOSTADDR`가 설정되지 않았는지 확인한다. 기존 DEV SSH 터널 포트나 운영 연결을 재사용하지 않는다. 루프백/DB 이름만으로 격리를 증명할 수 없으므로 실제 로컬 인스턴스·포트·DB·역할·빈 상태를 독립 확인하고 `psql -X -w -v ON_ERROR_STOP=1 -c "SELECT current_database(), current_user, current_setting('server_version_num')::int / 10000 AS pg_major, current_setting('transaction_read_only'), pg_is_in_recovery();"` 결과가 지정 DB/역할, 17, off, false와 일치할 때만 진행한다. 이 독립 격리 터미널에서만 필요 시 조사용 읽기 전용 PGOPTIONS를 해제하고 새 연결을 확인한다. 불일치/접속 오류 시 중단한다.
- 확인된 빈 격리 DB에만 초기 archive를 복원하고 같은 접속 설정으로 `python scripts/dev_seed_v21.py --mode review --action check`, `python scripts/dev_seed_v21.py --mode review --action verify --demo-date 2026-12-08 --pre-credit-p02`, `python scripts/verify_demo_date_finance.py 2026-12-08`을 실행한다. 전용 자료에서 표준 verify(전용 옵션 생략)는 실패해야 정상이다. 표준 archive를 선택한 경우 별도 빈 격리 DB에 복원하고 같은 날짜 표준 verify만 사용한다. 실제 DEV 적용 승인과 무관한 초기 자료 검증이며, 실제 DEV 이력 복원이나 운영 검증에 review 모드를 사용하지 않는다.
- GitHub artifact digest와 ZIP SHA-256, 압축 해제된 `COMMIT_SHA`의 tested_commit/pr_head, `SHA256SUMS`의 dump SHA-256 및 `pg_restore --list` TOC를 대조한다. `Get-FileHash -Algorithm SHA256 <file>`(PowerShell), `sha256sum <file>` 및 압축 해제 경로에서 `sha256sum -c SHA256SUMS`(Linux). 불일치 시 중단.
- 초기 금융 원천 78행은 해당 날짜 KST 06:00 동일 기준, 견적은 23:59:59부터 만료. 서버 시계를 바꾸지 않는다. 12/06은 실호출 금지. 12/07~10도 당일만 실제 시연. 11/25 원본과 독립 fixture는 별도 보존.
- #118 모의 실행 또는 #133 모의 신규 급여 입금 뒤 finance_sync 시각·행 수와 거래/잔액/계획/승인/실행은 고객별로 달라질 수 있다. 사용 이력 archive에는 초기 verify/초기 78행 동일 시각 검사를 적용하지 않는다. 이전 토큰·원천 버전과 호환되는 WAS를 확인한다. #67 동일 날짜 지정 고객 반복 시연은 별도이며 전체 DB 날짜 전환으로 대체하지 않는다.

## 3. 서버 가동 후 읽기 전용 조사

실제 접속 경로는 인프라의 접근 제한 안내를 따른다. 다른 작업 터미널·포트를 재사용하지 않는다. 예: 기존 로컬 15432와 격리 검증 25432 사용 시 별도 미사용 루프백 포트를 선택한다. SSH 지문은 독립 확인하고 공유 키/비밀번호를 CLI나 출력에 넣지 않는다. Windows에서 기존 PostgreSQL 17 도구를 PATH에 추가하고 `-P pager=off`를 사용한다. Windows psql 지역화 출력 인코딩 오류가 발생하면 현재 터미널에서 `chcp 65001`, `PGCLIENTENCODING=UTF8`, `LC_ALL=C`, `LANG=C`, `PYTHONUTF8=1` 설정 후 재검증; traceback이 있으면 exit 0이라도 성공으로 기록하지 않는다.

Windows PowerShell 예시(승인된 터널과 실제 역할을 확인한 뒤 값 입력):
```powershell
$env:PGHOST = '<approved-loopback-or-dev-host>'
$env:PGPORT = '<approved-port>'
$env:PGDATABASE = '<approved-dev-db>'
$env:PGUSER = '<approved-inventory-role>'
$env:PGCLIENTENCODING = 'UTF8'
$env:PGOPTIONS = '-c default_transaction_read_only=on'
# 직접 원격 접속이면 verify-full 및 승인 CA 경로 지정, SSH 터널은 서버 지문 검증.
psql -X -W -P pager=off -v ON_ERROR_STOP=1 -c "SELECT current_database(),current_user,current_setting('transaction_read_only'),pg_is_in_recovery();"
# 승인된 역할 이름만 전달. 운영 결과는 비공개 위치에 저장.
psql -X -W -P pager=off -v ON_ERROR_STOP=1 -v app_role=wlp_app -f docs/erd/v2.1/dev-apply/inventory.sql -o '<private-dir>/inventory.txt'
```

Linux의 승인된 관리자 터미널에서도 같은 `psql` 명령을 사용한다. `export PGOPTIONS='-c default_transaction_read_only=on' PGCLIENTENCODING=UTF8`, 승인된 `PGHOST/PGPORT/PGDATABASE/PGUSER` 및 인증 경로를 준비한다. `PGSERVICE/PGSERVICEFILE/PGHOSTADDR` 등 우회 접속 설정이 없는지 확인한다. 직접 원격 연결은 `PGSSLMODE=verify-full`, `PGSSLROOTCERT` 승인 CA 및 `PGGSSENCMODE=disable`을 사용한다.

inventory는 읽기 전용이다. 실제 연결 역할이 제한되어 전체 행 수, 다른 세션 상태, cluster ID 또는 권한을 볼 수 없으면 결과를 완료로 처리하지 않는다. DBA가 독립 경로로 확인한다. `app_role`은 실제 앱 역할로 대조하며 문서의 역할명이 실환경과 같다고 가정하지 않는다. `pg_control_system()` 권한을 임의 부여하지 않는다. `post-schema-check.sql`은 보조 조회이며 모델 전체의 check를 대신하지 않는다.

인프라 [운영 PR #22](https://github.com/won-payday/infra/pull/22)는 아직 Draft 기준이며 `validate`와 AI none override가 기록되어 있다. 서버가 켜지면 실제 Compose 라벨·WAS 수·배포 digest/Git SHA의 연결 증거·DB 이미지/확장 버전·Jenkins 상태·실제 provider/모의 금융 설정을 확인한다. secret이 포함될 수 있는 전체 env/compose config를 출력하지 않는다. 개발 코드의 기본 update 설정을 실환경의 실제 설정으로 간주하지 않는다.

## 4. 기존 DB 보존 및 복원 시험

1. 작업 시간/범위와 복구 책임자를 합의한다. 기존 자동 배포의 완료 및 실행/대기 Job 없음, 작업 중 재배포/WAS 재기동 없음이 확인된 뒤 모든 WAS 쓰기·외부 작업을 중지한다. 이를 보장할 수 없으면 필요한 동안만 Jenkins 배포를 승인된 방법으로 일시 보류하고 확인 전에는 작업을 시작하지 않는다. 백업·복원·검증이 끝날 때까지 쓰기 중지와 재기동 방지 상태를 유지한다. 유효 analysis_session 작업권, PENDING/UNKNOWN 실행, 유효 승인·확인 증빙 및 준비 트랜잭션을 확인해 해결/보존 계획을 정한다. 임의 취소/삭제/세션 종료 금지. 중지 후 inventory 재실행.
2. 승인된 관리자 역할로 원본 DB의 식별값을 독립 확인하고 `history-fingerprint.sql`을 실행한다. 쓰기 중단 상태에서만 유효한 비교 증거다. 같은 PostgreSQL major/확장·역할/locale 설정의 별도 복구 DB를 준비한다. 실제 원본과 복원 대상의 이름/OID/system_identifier를 각각 확인한다.

```bash
# Linux: 실제 값은 독립 확인 후 지정; 승인된 libpq 접속 및 보안 저장 경로 사용.
psql -X -w -qAt -v ON_ERROR_STOP=1 -v expected_db="$APPROVED_DB" -v expected_db_oid="$APPROVED_DB_OID" -v expected_system_identifier="$APPROVED_SYSTEM_ID" -f docs/erd/v2.1/dev-apply/history-fingerprint.sql -o "$PRIVATE_DIR/before.txt"
# Windows: 동일 psql 명령에서 $APPROVED_DB 등을 PowerShell 변수로 치환, psql -o 사용.
```

3. 전체 `pg_dump -Fc`는 owner/ACL 생략 없이 백업한다. 인프라 런타임이 실제 승인·확인되면 `wlp-dev.sh backup`(postgres 역할) 및 `wlp-dev.sh restore <dump> <new-wlp_restore_name>`을 신규 별도 복원 시험에 활용. 이 도구의 새 DB 이름 제한을 해제하거나 기존 wlp에 복원하도록 변경하지 않는다. 미확인 런타임이라면 관리자 승인 경로로 수행한다. dump 체크섬, TOC, 크기, 생성 시각, 원본 SHA/digest, 원본 DB 식별 증거를 비공개 보관. PowerShell에서는 `pg_dump --format=custom --file=<private-path>`를 사용하고 바이너리 파이프/리디렉션으로 파일을 훼손하지 않는다.
4. **복원 전용 터미널**을 따로 열고 승인된 신규 격리 DB의 PGHOST/PGPORT/PGDATABASE/PGUSER 및 인증 경로를 직접 설정한다. 조사 터미널의 환경 변수를 자동 상속한다고 가정하지 않는다. 해당 신규 DB의 이름/OID/system_identifier, Primary 여부, 역할/권한 및 빈 상태를 독립 확인한다. PGSERVICE/PGSERVICEFILE/PGHOSTADDR 등 우회 접속 설정이 없어야 하며 원본 DEV 연결이나 다른 기존 DB라면 중단한다. 원본 조사 터미널의 읽기 전용 설정은 유지한다.

   확인된 격리 복원 터미널에서만 조사 단계의 PGOPTIONS 읽기 전용 설정을 해제한다(PowerShell: `Remove-Item Env:PGOPTIONS -ErrorAction SilentlyContinue`, Linux: `unset PGOPTIONS`). 다른 필수 연결 옵션이 있었다면 승인된 값만 복원 전용으로 재설정한다. 명시한 동일 접속 대상으로 새 연결을 열어 `SHOW transaction_read_only;`가 off인지 확인한다. 서버/역할 차원의 읽기 전용을 강제로 변경하지 말고 on이면 중단한다. 복원 예시(격리 DB만, owner/ACL 유지): `pg_restore --host=<approved-isolated-host> --port=<approved-isolated-port> --username=<approved-restore-role> --dbname=<new-isolated-db> --exit-on-error --single-transaction <dump>`. 접속 인증은 승인 경로를 사용한다.

   복원 후 읽기 전용 검사 세션에서 복원 대상의 독립 식별값을 사용해 fingerprint를 생성한다. **삭제된 컬럼의 물리적 빈 슬롯(attnum)은 pg_dump/restore 과정에서 압축될 수 있다.** fingerprint는 남은 컬럼의 attnum 순서를 기준으로 연속 논리 순번을 사용하며 컬럼 이름·순서·타입·정의·권한 대조는 유지한다. 출력 형식이 바뀌었으므로 원본과 복원본 모두 동일한 최신 스크립트로 지문을 다시 생성한다. 기존 버전 지문과 직접 비교하지 않는다. `Get-FileHash` 또는 `sha256sum`으로 before/after를 비교한다. 불일치, 권한 부족, foreign table/large object 발견, 예상 밖 객체 또는 오류 시 중단.
5. fingerprint는 행/스키마/컬럼/제약/인덱스/시퀀스/일부 ACL·owner를 대조하는 보조 도구이다. 모든 DB 전역 객체·DB 수준 ACL/owner·설정·역할/멤버십·확장·함수/뷰 정의·트리거/RLS 정책·외부 의존성·tablespace를 완전히 보증하지 않는다. 관리자 별도 카탈로그·schema-only dump 및 실제 앱 역할 테스트로 대조한다. 실제 데이터/권한을 무조건 복사하거나 roles dump를 공유하지 않는다. 보관/정리/복구 책임자 및 만료를 기록한다. 승인 전 원본/백업/복원 DB 삭제 금지.

## 5. 대상 상태별 적용 결정 (실제 쓰기 명령은 승인 계획에서 확정)

| 실제 조사 결과 | 절차 |
| --- | --- |
| 완전히 빈 승인된 합성 DEV | #13 최신 스키마 생성 또는 승인된 초기 archive 복원 경로 중 하나만 선택. 제약·권한·초기 verify까지 확인. validate 모드로 빈 DB를 기동하지 않음 |
| 기존 구스키마/보존 대상 데이터 | 기존 행·증빙 보존. 실제 정의와 변경 SQL 비교 후 승인된 좁은 변경만 적용. 신규 Seed 전체 재적재 금지 |
| 기존 사용 이력이 있는 합성 wlp의 날짜 교체 | 기존 전체 백업 및 격리 복원 성공 + 교체 범위와 실행 역할, ACL/잔존 객체 및 롤백 승인 후 별도 운영 계획. 직접 `--clean`/DROP/TRUNCATE/DELETE 금지 |
| 비합성·타 서비스·예상 밖 데이터/대상 | 중단. 인프라와 데이터 소유자 검토 |

기존 스키마가 구 CHECK라면 [20261206_apply_keep.sql](../../changes/20261206_apply_keep.sql)은 정확한 구/신 CHECK 정의를 비교하며 nullable applied_source_as_of 추가 및 기존 NULL 보존을 수행한다. Hibernate update는 기존 CHECK 변경을 보장하지 않는다. 이미 신규 정의라면 다시 변경할 필요 없다. 실제 확인 후 관리자 승인 SQL을 별도 격리 검증하여 적용한다. 다른 기존 SQL도 과거 버전 전용이며 전부 순차 실행하지 않는다. 기존 값·증빙을 임의 수정하지 않는다. #114는 이미 머지되었지만 실제 배포 상태는 미확인이다.

초기 CI archive는 owner/ACL을 생략했으므로 실제 DB의 소유권·기본 권한을 자동 복원하지 않는다. 승인된 격리 환경에서 실제 역할 구성과 schema/table/sequence 권한, pgvector 및 archive 외 객체를 먼저 대조한다. 앱 역할에 필요한 읽기/쓰기/시퀀스 및 finance_sync 갱신 권한과 Hibernate validate를 검증한다. 광범위 GRANT, 관리자 역할로 무조건 복원, 기존 권한 제거 금지. 공유 DEV 교체 명령은 현재 조사/승인 전에는 확정할 수 없다.

## 6. 초기 적용 뒤 검증 및 계정 활성화

승인된 정확한 배포 SHA의 코드에서 아래 확인값을 해당 대상에만 설정한다. 초기 비활성 상태에서만 verify. `check`/`verify`는 세션 TEMP DDL을 사용하므로 엄밀한 읽기 전용 모드가 아니다. 읽기 전용 조사와 다른 승인된 작업 터미널을 사용한다. 새 터미널에서 승인된 실제 대상 PGHOST/PGPORT/PGDATABASE/PGUSER를 다시 명시하고, PGSERVICE/PGSERVICEFILE/PGHOSTADDR 등 우회 접속 설정을 확인한다. 직접 원격 접속이면 승인된 TLS/CA 설정을 유지한다. **psql -w는 비밀번호를 묻지 않으므로** 접근 제한된 PGPASSFILE(또는 승인된 libpq 비대화형 인증)을 먼저 준비한다. 비밀값은 CLI/문서/출력에 넣지 않는다. 대상 식별값과 역할/권한을 독립 확인한 후에만 해당 작업 터미널의 조사용 PGOPTIONS를 해제하고, 새 연결의 읽기 전용 설정을 확인한다. 권한·인증 부족이나 예상 밖 연결이면 중단한다. Linux에서는 동일 이름을 export하고 python3를 사용한다.
```powershell
# 별도 작업 터미널에서 실제 승인값으로 치환. 경로는 비밀값이 없는 접근 제한 파일 경로.
$env:PGHOST = '<approved-host>'
$env:PGPORT = '<approved-port>'
$env:PGDATABASE = '<approved-dev-db>'
$env:PGUSER = '<approved-work-role>'
# PGPASSFILE 등 승인된 비대화형 인증 및 연결 보안 설정 준비
# 독립 대상/권한 확인 후 이 작업 터미널에만 적용
Remove-Item Env:PGOPTIONS -ErrorAction SilentlyContinue
psql -X -w -P pager=off -v ON_ERROR_STOP=1 -c "SELECT current_database(),current_user,current_setting('transaction_read_only'),pg_is_in_recovery();"
# 대상/역할 일치, read_only=off, recovery=false가 아니면 중단
$env:PAYDAY_DEV_SEED_CONFIRM = "DEV:${env:PGHOST}:${env:PGPORT}/${env:PGDATABASE}"
$env:PAYDAY_DEV_SYSTEM_IDENTIFIER = '<independently-confirmed-system-id>'
$env:PAYDAY_DEV_DATABASE_OID = '<independently-confirmed-db-oid>'
$env:PAYDAY_DEV_DDL_CONFIRM = "APPROVED:$env:PAYDAY_DEV_SEED_CONFIRM"
$env:PAYDAY_DEMO_SEED_DATE_CONFIRM = '<approved-YYYY-MM-DD>'
python scripts/dev_seed_v21.py --mode dev --action check
# 오류·traceback 없는 exit 0일 때만 다음 단계
# 아래 두 가지 자료 중 실제 승인한 하나만 선택한다.
# 표준:
python scripts/dev_seed_v21.py --mode dev --action verify --demo-date $env:PAYDAY_DEMO_SEED_DATE_CONFIRM
# P02 입금 전 전용 (표준 verify 대신):
# $env:PAYDAY_DEMO_PRE_CREDIT_CONFIRM = "P02:$env:PAYDAY_DEMO_SEED_DATE_CONFIRM"
# python scripts/dev_seed_v21.py --mode dev --action verify --demo-date $env:PAYDAY_DEMO_SEED_DATE_CONFIRM --pre-credit-p02
```

초기 기대값: 두 자료 모두 39테이블/642컬럼, P01~P05 5고객, 78 finance_sync 행 및 해당 날짜 06:00 KST. 표준 은행 거래 106건/당일 급여 5건(12/06은 12/04 보정 입금), 전용 105건/당일 급여 4건(P02만 미입금). 잘못된 variant의 verify가 실패한다고 DB 오류로 판단하거나 조건을 완화하지 않는다. verify 이후 활성화 전 기존 인증 폐기 경로와 시연 종료 담당자/시각 및 기존 JWT 거절 검증을 확정한다. 승인된 비밀관리 경로에서 개별 raw BCrypt cost 12 해시를 `PAYDAY_DEMO_PASSWORD_HASH_P01`~`P05`에 임시 주입. 표준은 `python scripts/activate_demo_accounts.py --dev --demo-date $env:PAYDAY_DEMO_SEED_DATE_CONFIRM`, P02 입금 전 전용은 같은 날짜·전용 확인값을 유지하고 `python scripts/activate_demo_accounts.py --dev --demo-date $env:PAYDAY_DEMO_SEED_DATE_CONFIRM --pre-credit-p02`를 사용한다. 실제 선택한 자료에 맞는 명령 하나만 최초 1회 실행하여 내부 고객 ID 유지 및 5개 계정 원자 활성화(PAYDAY/PAYDAY02~05). 이미 활성화된 DB에 재실행하지 않는다. 평문·해시·토큰 출력 금지. 임시 환경변수 제거는 DB 계정 폐기가 아니다. [시연 계정 종료/폐기 절차](../../../seed/v2.1/DEMO_SETUP.md)에서 승인된 비활성화/기존 JWT 거절 방법을 확정할 때까지 실제 활성화 보류.

## 7. 스모크 및 실패 대응

- Infra는 승인된 digest의 WAS를 기동하고 health, 스키마 validate, DB 연결/권한, JWT/약관/모의 금융 조회 설정 및 Gemini provider의 실제 주입을 확인한다. 이미 실행 중인 WAS의 환경 변경에는 승인된 컨테이너 재생성, 미기동이면 최초 기동 절차를 사용한다. 실제 모델 사용은 #120 승인 범위 내, [DEV AI 배포 전 확인표](../../../ai/DEV_AI_PREFLIGHT.md)를 따른다. 키/원문 로그 금지. 모델 비용을 health 호출에 포함하지 않는다.
- 신규 입금 촬영 시에만 won-payday/infra#27의 전용 토큰/기능 활성화/관리자 경로 제한 검증을 선행한다. P01 기존 급여 수동 배분을 먼저 확인하고, P02는 과거 급여를 적용하지 않은 상태에서 최초 설정 및 API-24 대기(currentSalaryId=null, availableSalaryId 존재)를 확인한다. 승인된 운영자만 당일 06:00 이후 `POST /api/v1/internal/demo-payroll-deposits`에 12/08 실제 날짜를 전달한다. 반환 MATCHED/신규 salaryId/280만원 및 최초 입금 시각, API-24 자동 배너, API-13 한도·이후 배분, 재요청 중복 방지를 확인한다. 고객 브라우저에서 내부 API 또는 키를 사용하지 않는다. 이후 초기 verify 재실행 금지. 촬영 종료 후 기능 OFF·키 폐기 및 접근 차단 확인. 반복 신규 입금 재연을 위해 같은 고객 거래/시각을 임의 변경하지 않는다.
- 당일 06:00 KST 이후 로그인, 세 기관 동의/조회, 급여·생활비 계좌 설정, 선택 원금, 분석/후보, 선택/수정, 최종 적용(KEEP), 승인/모의 실행 및 조회·캘린더/대시보드를 BE/FE 함께 확인. 실제 금융 거래 아님. 실패/미확인 조건을 우회하지 않는다. 사용자 승인 없는 모의 실행·교체 금지. 이전 JWT 및 만료 견적이 거절되는지 별도 검증.
- 실패하면 서비스 쓰기/배포 재개 금지. 트랜잭션 중 오류는 롤백/실제 상태 확인; 커밋 여부가 불명확하면 재실행 금지. 커밋 후 오류는 보존된 직전 archive 및 검증된 호환 FE·BE digest 쌍으로 별도 승인 복구(이력 보존, 격리 시험·권한 검증, 재개 승인). 구 BE 호환 검증·승인 없는 BE 단독 롤백 금지. 신규 KEEP 행/고객별 source 시각이 있는 DB에 구버전·구 CHECK를 강제 적용하지 않는다.
- 날짜 교체 전 매회 실제 사용 이력 백업·격리 복원·교체 승인 반복. 정상 검증과 재개 승인 이후에만 일시 보류가 있었다면 기존 자동 배포 상태로 복구한다. 시연 종료 시 계정 폐기 및 접근 제한·기존 토큰 차단을 확인한다. #70은 실제 승인/적용/통합 검증까지 완료해야 종료한다.

## 8. 확인된 격리 증거 (실제 DEV 적용 아님)

- 이전 e274b9b 날짜별 CI 5/5: Hibernate 생성, 제약 보완/원자 적재, 중복 적재 거절, 독립 산술, HTTP/Java 회귀, archive 복원/활성화 가드. 실제 Gemini/FE/운영 권한은 이 CI로 증명하지 않음.
- 12/07 담당자 Windows 로그: PostgreSQL 17.12 클라이언트 + 별도 postgres:17 컨테이너, archive SHA/commit/TOC/원자 복원 성공. 39/641/5/78 및 기준시각 일치, check/verify exit 0(초기 UnicodeDecodeError는 UTF-8 환경 설정 후 오류 없는 재실행으로 해결). 독립 산술 4916/863/2945/48842/52749원 일치(적금은 산술값).
- 읽기 전용 SQL 3종 정상 실행 및 별도 신규 로컬 DB에 full custom dump(owner/ACL 생략 없음) 복원, fingerprint 전후 6/6 일치. 이 증거는 담당자 제공 로그이며 이전 fingerprint 형식, 초기 합성 DB와 postgres 역할에 한정한다. 리뷰 후 논리 컬럼 순번 형식으로 원본/복원본을 다시 생성해야 한다. 실제 사용 이력/운영 권한·DB 전역 설정은 미확인. 새 PostgreSQL 17 CI의 삭제 컬럼/읽기 전용/논리 순서 회귀는 별도 실행 결과로 판단한다.
- #129 이전 1b25154의 [JPA PostgreSQL 격리 복원 회귀](https://github.com/won-payday/backend/actions/runs/47680721209/job/146180875556) 및 전체 CI 통과 확인. #133 최종 PR head 6243331의 [신규 입금 전용 CI 5/5](https://github.com/won-payday/backend/actions/runs/47683501814), [표준 날짜별 CI](https://github.com/won-payday/backend/actions/runs/47683501822) 및 기타 검사 성공 확인. #133 병합 develop 9b30b27의 [push CI](https://github.com/won-payday/backend/actions/runs/47683824568) 성공. 서로 다른 head의 archive를 최종 배포 근거로 섞지 않는다. #129 정합화 head 187e68e의 PR 검사 7회(규칙 2회 포함) 성공, [표준 날짜별 CI](https://github.com/won-payday/backend/actions/runs/47685235703) artifact 5개 및 [입금 전 CI](https://github.com/won-payday/backend/actions/runs/47685235849) P02 artifact 4개 확인. 이는 이전 PR head의 검증 이력이며 새 문서 head 및 실제 최종 배포 SHA 기준 두 수동 workflow 실행은 별도.
- 로컬 Gradle 전체 테스트를 이번 문서 작업에서 새로 실행하지 않았다. 기존 final SHA CI와 담당자 로그를 구분하며 이 PR의 CI/리뷰는 별도로 확인한다. 실제 서버가 중지되어 읽기 전용 조사도 아직 못 했으므로 적용 명령과 권한은 서버 가동 후 확정.

### #152 미배분액 스냅샷 추가 (2026-12-07)

- 신규 계획의 미배분액 의미를 적용 이후에도 보존하기 위해 nullable BIGINT 1개와 CHECK 1조건을 추가한다. 39/642, 225조건. 기존 계획/거래/실행 기록은 변경하지 않는다. 신규 archive는 최종 SHA로 생성한다.
- 기존 39/641 DB 유지 시 #70 식별·백업·쓰기 중단·활성 실행 확인·승인 절차를 먼저 완료하고, 격리 복제본에서 `docs/erd/changes/20261207_plan_unallocated.sql`을 `-v approved_db=<검증 DB명>`으로 2회 실행해 확인한다. 실제 DEV에는 승인된 정확한 DB명으로 실행하며 Hibernate update만으로 CHECK가 갱신된다고 가정하지 않는다. 기존 기록의 NULL은 역산/backfill하지 않는다. 구/신 WAS 혼용·구 archive 복원 금지. 적용 전후 기존 컬럼과 행 데이터 및 실행/승인 증빙이 보존되는지 확인한다. 이번 PR은 실제 DEV 적용 승인/실행이 아니다.

## #154 PWA 추가 후보 — 촬영 이후 별도 승인 (현재 운영 미변경)

- 위 #153(39/642) 배포·복원 경로는 유지한다. #154는 #153 머지 41e4e1c 기준 39/642 → 42/665 후보이다. 기존 39/641이면 #153의 승인된 선행 변경 및 검증부터 완료한다. #154 DDL은 39/642와 정확한 #153 CHECK, 대상 DB명/OID/system identifier를 확인해야만 신규 알림 테이블을 추가한다. 구 archive를 새 이미지에 그대로 복원하지 않는다.
- 기존 DB에 데이터를 유지하는 경우 두 WAS 쓰기 중지, 정확한 대상 및 #70 승인, 전체 백업·격리 복원, 기존 데이터/권한 및 #153 적용 증거 확인 후 [추가 DDL 검토안](../../changes/20261207_pwa_push_additive_review.sql)을 적용한다. 새 스키마는 42/665 및 CHECK 231조건/41개 객체. 활성 데이터가 있는 DB에는 초기 Seed verify를 실행하지 않는다. 별도 날짜별 archive는 최종 SHA로 재생성한다.
- [PWA 연동 계약](../../../api/PUSH_IMPLEMENTATION.md): 기본 OFF, 실제 외부 통신 및 FE #82 실기기 검증 전 머지/배포 금지. #154 때문에 현재 #153 DEV 설정이나 운영 DB를 변경하지 않는다.

### #155 급여 설정 조회 컬럼

#154에 이어 신규 `payday_setting.company_display_name` VARCHAR(100) NULL 추가. 기존 DB를 보존하는 경우 승인된 [SQL](../../changes/20261207_payroll_display_name.sql)을 새 WAS 기동 전 대상 DB명·OID·시스템 식별자 확인 후 적용·검증하거나 예정된 신규 스키마 archive를 사용한다. 기존 Jenkins/Compose/환경변수/DDL 설정은 변경하지 않는다. 기존 42/665 archive에는 이 컬럼이 없다. 이전 #154 업그레이드가 필요한 경우 #153→#154→#155 순서로 준비한다. 최종 동일 SHA archive/이미지 사용 및 기존 #70 운영 절차 유지.

### #206 DB 사전 준비 (미승인 후보)
기존 42/666에서 43/670으로 단일 익명 행사 상태 테이블만 추가한다. `APP_PRESENTATION_ENABLED=false`여도 신규 Entity를 validate하는 WAS는 신규 테이블이 필요하다. 따라서 #205 선행 병합 후 #206 병합/자동 배포 전에 실제 대상·백업·격리 복구·보존·기존 정확한 42/666·권한 및 승인 SQL 경로를 확인한다. [격리 전용 SQL](../../changes/20261209_presentation_state_additive_review.sql)은 DEV에 직접 실행하지 않는다. 승인된 운영 DDL/동일 SHA 신규 archive 중 보존 가능한 한 경로를 선택한다. 공유 기존 고객/금융 데이터 삭제 금지. 새 빈 테이블 및 두 WAS 동일 행사 설정·권한 확인 후 애플리케이션 배포, 실제 Gateway 부하 및 FE 검증 후에만 활성화. 롤백 시 방송 OFF, 현재 DB와 구 WAS 호환 확인; 테이블 DROP/전체 복원 자동 실행 금지.

### #206 운영 추가 SQL 후보 — DB 보존 우선 (실제 적용 미승인)

**선택:** 기존 DEV의 사용 이력을 유지하며 신규 빈 테이블 하나만 추가한다. 초기 archive 복원, Seed 재적재, 기존 테이블 DROP, 전체 DB 초기화, 자동 DDL 및 인프라 파일 변경은 하지 않는다. #207 병합 후 develop `6125ebf` 42/666 기준. #209 구현 head `f14ee4b`의 CI는 100기기 통합·42→43 전환·백업/복원까지 PASS. 이 결과는 운영용 추가 SQL 후보와 실제 DEV의 승인·권한·접속 확인을 대체하지 않는다.

| 순서 | 담당/필수 증거 |
| --- | --- |
| 1. 배포 보호 | 채원+루비: 기존 WAS 이미지 SHA/digest, 실제 DB명/OID/system_identifier, 앱/DDL 역할, PG17 primary, 현재 스키마 및 권한을 §3 inventory로 독립 확인. Jenkins 자동 배포와 모든 쓰기/스케줄러·외부 DDL 중지/활성 작업 확인. #70에 승인 여부를 비공개 기록. |
| 2. 보존 | §4 전체 custom dump(owner/ACL 유지), SHA256/TOC, 별도 신규 격리 DB 복원, 원본/복원 fingerprint 일치. 기존 사용 이력을 초기 Seed verify로 검사하지 않는다. |
| 3. 기준선 검증 | 기존 42/666 모델 SHA(실제 배포 SHA 또는 6125ebf와 정합 확인)에서 승인된 TEMP DDL 권한으로 dev_seed_v21.py --mode dev --action check. 숫자만 일치하는 DB를 승인하지 않는다. 이미 43/670·다른 구조이면 SQL 실행 금지, 실제 모델/권한 대조로 분기. |
| 4. 격리 적용 | [운영 추가 SQL 후보](../../changes/20261209_presentation_state_dev_candidate.sql)를 복원본에 그 대상의 독립 식별값·승인값으로 적용. 기존 데이터/권한·시퀀스 지문 차이가 없고 새 테이블만 생겼는지 확인. 새 모델 check와 제한 앱 역할의 SELECT/INSERT/UPDATE/DELETE 검증, 테스트 행은 롤백. 최신 CI의 운영 후보 검증도 확인. |
| 5. 실제 적용 | 위 증거 및 팀 승인 후에만 같은 파일을 실제 DEV 대상에 수동 적용. 두 WAS/외부 쓰기 중지 유지. 적용 전후 지문 대조 및 새 모델 check, 앱 권한 확인. 성공 커밋 후 확인 불가면 재실행 금지. |
| 6. 배포/재개 | 스키마 43/670·신규 0행·CHECK 및 앱 권한 증거 확보 후 사용자만 #209 머지. 같은 배포 SHA/digest의 WAS, 기본 OFF, health/validate, 기존 고객 로그인/조회 및 DB 정합성 확인 후 재개. FE/Gateway/100명 이상 실환경 부하·승인 후에만 방송 ON. |

#### PowerShell: 승인된 별도 작업 터미널에서만

§3/4/6과 동일한 접속·인증 규칙을 사용한다. 운영 식별값은 현재 연결에서 자동 채우지 말고 독립 확인값으로 입력한다. 예시는 실제 환경 값이 아니다. 모든 비밀 및 증거는 GitHub/메신저가 아닌 승인된 접근 제한 위치에 보관한다. 원격 연결이면 승인 TLS/CA와 GSS 우회 방지 설정을 유지한다. 아래는 **승인 후 수동 적용 절차**이며 아직 실행하지 않았다.

```powershell
# 먼저 최신 #209 작업 브랜치의 파일 및 SHA 확인. 이 터미널은 독립 승인된 작업 대상만 사용.
$env:PGHOST = '<approved-host>'
$env:PGPORT = '<approved-port>'
$env:PGDATABASE = '<approved-db>'
$env:PGUSER = '<approved-ddl-role>'
$DbOid = '<independently-confirmed-db-oid>'
$SystemId = '<independently-confirmed-system-id>'
$AppRole = '<approved-runtime-role>'
$PrivateDir = '<existing-access-restricted-directory>'
# PGPASSFILE 또는 승인된 인증 준비, PGSERVICE/PGSERVICEFILE/PGHOSTADDR 미설정 확인.
# §3 읽기 전용 inventory 및 §4 백업·격리 복원·쓰기 중단 증거를 먼저 확보.
# 승인된 작업 터미널의 조사 전용 PGOPTIONS만 해제; 필요한 다른 옵션은 보존.
Remove-Item Env:PGOPTIONS -ErrorAction SilentlyContinue
psql -X -w -v ON_ERROR_STOP=1 -c "SELECT current_database(),current_user,current_setting('transaction_read_only'),pg_is_in_recovery();"
if ($LASTEXITCODE -ne 0) { throw 'Target check failed' }
# 실제 값 일치/read_only=off/recovery=false 및 팀 승인 수동 확인 후에만 다음 블록 실행.
$ArgsForTarget = @('-v',"expected_db=$env:PGDATABASE",'-v',"expected_db_oid=$DbOid",'-v',"expected_system_identifier=$SystemId")
psql -X -w -qAt -v ON_ERROR_STOP=1 @ArgsForTarget -f docs/erd/v2.1/dev-apply/history-fingerprint.sql -o "$PrivateDir/before-206.txt"
if ($LASTEXITCODE -ne 0) { throw 'Before fingerprint failed' }
# 실제 승인 후만, 승인 문자열은 해당 DB 식별값에 한정됨.
$Approval = "ADD_PRESENTATION_STATE:${env:PGDATABASE}:${DbOid}:${SystemId}"
psql -X -w -v ON_ERROR_STOP=1 @ArgsForTarget -v "expected_role=$env:PGUSER" -v "app_role=$AppRole" -v "approval=$Approval" -f docs/erd/changes/20261209_presentation_state_dev_candidate.sql
if ($LASTEXITCODE -ne 0) { throw 'DDL failed or outcome uncertain: stop; inspect before retry' }
psql -X -w -qAt -v ON_ERROR_STOP=1 @ArgsForTarget -f docs/erd/v2.1/dev-apply/history-fingerprint.sql -o "$PrivateDir/after-206.txt"
if ($LASTEXITCODE -ne 0) { throw 'After fingerprint failed: stop deployment' }
```

지문 비교는 같은 #70 스크립트·같은 역할·같은 읽기 조건으로 수행한다. after에서 **public.presentation_state에 해당하는 relation 1, column 4, constraint 2(PK와 결합 CHECK), index 1(PK), rows 1(0행)** 기록만 제외한 나머지 JSON 행이 before와 순서까지 동일해야 한다. 모든 차이를 무시하거나 새 테이블 이외의 변경을 허용하지 않는다. #70에서 정한 별도 DB 권한/객체 비교, 새 #209 모델 check 및 실제 앱 역할 권한 검증도 필요하다. 새 테이블의 owner와 기본 ACL에 예상 외 권한이 있으면 자동으로 다른 역할을 변경하지 말고 담당자와 협의한다.

**장애 대응:** DDL은 단일 트랜잭션이며 이름/OID/시스템 ID/역할/승인/기준선/권한 불일치 및 재실행을 거절한다. 커밋 여부 불명확 시 현재 스키마와 지문을 읽기 전용 확인하기 전 재시도하지 않는다. 방송 OFF 유지. 새 WAS 실패 시 보존된 이전 이미지의 추가 테이블 호환성·기존 기능을 격리 검증 후 승인 경로로 복귀한다. 새 테이블 DROP이나 기존 archive 복원을 자동으로 하지 않는다. DB 전체 복원은 실제 데이터 복구가 필요한 경우에만 별도 승인. 기존 계정 및 거래를 보존한다.
