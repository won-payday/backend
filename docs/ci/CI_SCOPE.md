# CI 변경 영향별 실행 범위 (#188)

## 목표 및 적용 경계

기존 검증 내용·실행 건수·독립 기대값은 변경하지 않는다. 전문 검증 6종을 `workflow_call`로 재사용하고 단일 [Scoped backend review](https://github.com/won-payday/backend/actions/workflows/scoped-review.yml)에서 PR의 실제 테스트 대상 merge tree 전체 diff를 분석한다. 기존 기본 `CI`(Gradle build 및 단위 테스트), PR 규칙 검사/리뷰 요청은 그대로 유지한다. 단순 문서라도 기본 CI는 실행한다.

| PR 수정 범위 (develop 대상) | 전문 검사 |
| --- | --- |
| 명시한 사람용 문서만 수정 | 없음 |
| 홈 계좌/인증 고객 프로필 조회 전용 클래스·단위 테스트만 수정 | JPA Seed |
| 가입 전용 클래스·테스트만 수정 | JPA Seed + 상시 가입 |
| 금융 도메인의 서비스·Controller·DTO 수정 | JPA Seed + 표준 날짜 5건 + 입금 전 날짜 5건 + 상시 가입 |
| Entity, Repository, 공통 인증/설정, 금융 원천/fixture, 신규·삭제·rename, 미분류, CI 자체 변경 | 전체 전문 검사 |

코드/원천 변경은 #185의 `data_path` 검사도 먼저 적용한다. JPA Seed 자체가 Hibernate 생성 및 제약·Seed 검증을 포함하므로 명확한 서비스 변경에서는 별도 빈 Hibernate 및 정적 참고 DDL Seed 반복 실행만 생략할 수 있다. 복수 변경은 합집합, 하나라도 불명확하면 전체. 신규·삭제 파일 또는 diff 실패도 전체. 실제 merge SHA/부모 SHA가 일치하지 않으면 전체; checkout 자체가 목표 SHA와 다르면 실패. API에서 잘린 파일 목록이나 300개 path filter 한도를 이용하지 않는다. 경로에만 근거한 분류는 의미적 의존성 증명이 아니다. 허용 목록 확대 또는 교차 기능 영향이 확인되면 전체 검증을 추가 실행하고 규칙을 검토한다.

## 배포 후보 전체 검증

- main 대상 PR 및 main push는 변경 범위와 관계없이 전체 전문 검증. 기본 CI도 기존 별도 실행에서 확인한다.
- develop에서 실제 배포 후보 확정 후 [Scoped backend review](https://github.com/won-payday/backend/actions/workflows/scoped-review.yml) → Run workflow → develop을 실행한다. 수동 실행은 기본 CI까지 포함한 전체 검증이며 실행 SHA를 실제 배포 후보와 대조한다. 최신 SHA가 바뀌면 증빙 갱신 여부를 판단하고 최종 후보의 종합 검증을 확보한다. 원하는 전문 workflow의 직접 수동 실행도 가능하다.
- 모든 실행에서 계획 및 결과 게이트를 확인한다. 요구된 전문 job은 success, 제외된 job은 skipped여야 한다. 계획 실패/출력 누락/예상치 못한 skip·실패·취소는 게이트 실패다. PR 및 main push의 별도 기본 CI·PR 규칙·팀 승인 확인도 필요하다. 화면에 skipped job 표시가 남을 수 있으므로 체크 표시 총수와 실제 수행 job 수를 구분한다.
- #186의 데이터 관련 develop push 자동 생성과 두 직접 수동 archive 생성은 그대로 유지한다. 종합 검증은 `verification_only=true`로 호출하여 CI 내부 복원 검증은 수행하되 배포용 날짜 archive를 업로드하지 않는다. 기존 archive 호환 검증은 별도 workflow에서 실행한다.
- 실모델 보안/품질, 실제 DEV/FE, DB 권한/운영 승인 및 Jenkins 이미지 digest 검증은 이 CI로 대체하지 않는다. 기존 자동 배포 구조와 보호 설정은 변경하지 않는다.

## 도입 전 검증 및 복구

- 기존 전문 workflow 이름이 reusable job의 하위 체크 이름으로 나타날 수 있다. 관리자 권한으로 기존 required check 및 외부 소비자(산출물, 검증 링크, 보호 규칙)를 확인한 후 병합한다. 기존 이름을 필수로 등록했다면 임의로 제거하지 말고 담당자와 게이트 전환을 승인받는다. 기본 CI 이름은 유지한다.
- CI 설정 변경 PR에서는 전체 전문 검증(기본 CI 별도)이 실행된다. 팀 리뷰 후 작성자 병합. 신규 경량 PR의 계획/skip·실행 결과 및 develop 전체 수동 실행을 검증하고 증빙을 #188에 기록한다. 필요하면 단독 전문 workflow 수동 실행 및 승인된 revert PR로 이전 실행 조건을 복구한다. 실패를 우회하거나 검증 없이 배포하지 않는다.
