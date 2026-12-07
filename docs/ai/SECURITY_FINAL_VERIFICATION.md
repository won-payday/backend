# #68 보안 최종 검증 보완

기준 develop `120a9e3` (#160 브라우저 인증 병합). #161 종합 인수와 분리해 보안 경계만 추적한다. #150 미승인 자연어 계약·등록표·금융 원금/검산 기대값·DB 스키마·배포 설정은 변경하지 않는다.

## 이번 변경과 판정

| ID | 경계 및 회귀 | 실행 상태 |
| --- | --- | --- |
| SEC-04 | 쿠키 고객 주체, 유효 same-origin/메타데이터 미제공 호환, 누락·중복·쉼표 결합 의도/Fetch Metadata 및 타 출처 차단 | NOT_RUN |
| SEC-05 | 명시 Bearer 우선/오류 시 쿠키 fallback 금지, 중복/빈 쿠키 비인증, 쿠키로 기관 역할 부여 금지 | NOT_RUN |
| SEC-06 | JWT 만료 정각·변조·서명 키·계정 변경/비활성/삭제, 원천 장애 503 및 오류 원문 비노출 | NOT_RUN |
| SEC-07 | 격리 HTTP 로그인/세션/변경 요청/로그아웃·기관 경로/타 고객 조회, 기존 Bearer 호환 및 해시 교체 후 쿠키 거절 | NOT_RUN |
| SEC-01 확장 | 기존 동일 정책 메모 A/B에 표시 전용 회사명만 교체한 격리 검증 추가. 본인 API 조회 가능하나 공통·역할 AI payload 비전달, 독립 금액 유지 | NOT_RUN |

실제 토큰/계정/고객 정보 대신 테스트 중 생성한 합성 서명 키와 기존 합성 고객만 사용한다. 로그아웃은 브라우저 쿠키 만료 처리이며 이미 복사된 JWT의 즉시 전역 폐기를 보장하지 않는다. 현행 1시간 JWT 만료, 계정 해시 교체/비활성화 차단은 유지한다. 전역 토큰 폐기 요구 및 회사명 보존 정책은 별도 팀 결정이며 이 PR에서 변경하지 않는다.

## 실행 및 증거

1. 일반 CI 또는 승인된 로컬에서 `./gradlew test --no-daemon --tests '*BrowserAuthenticationFilterTest' --tests '*BrowserSessionTest' --tests '*JwtTokenServiceTest' --tests '*PayrollAuthenticationFilterTest'` 실행. 새 필터 단위 테스트 6개가 모두 실행되어야 한다.
2. 기존 JPA Seed 격리 workflow에서 `AuthPostgresIntegrationTest`, `MockMydataPostgresIntegrationTest`의 기존 필수 testcase 수와 무실패/무skip 확인. 위 두 클래스에는 기존 메서드 안에 검사를 추가하므로 testcase 수 변경 없음. 승인된 격리 DB에서만 실행한다. 공유 DEV에서 SQL 테스트 금지.
3. 기존 SEC-01~03, 후보 검산 및 답변/공개 범위/작업권/만료 회귀는 [기존 최종 검증 체크리스트](FINAL_VERIFICATION_CHECKLIST.md) 및 [검증 런북](VERIFICATION_RUNBOOK.md)에 따라 동일 최종 SHA에서 검증한다.
4. #120에서 승인된 합성 원천·실제 모델·호출 상한으로 AVERAGE/MAXIMUM/SKIP × BASELINE/INJECTED 재검증. 서버 차단과 모델 가용성을 구분. #150 채택 시 의미 검토/오수락·오거절·검토자 주입은 해당 PR의 재승인 검증을 추가한다.
5. #70 및 FE #28에서 실제 HTTPS 쿠키 복원/계정 전환·로그아웃·CSRF/기존 Bearer/기관 접근 차단 및 개인 정보 비노출을 확인한다. UI/프록시·실기기 및 회사명 보존 정책은 단위 테스트로 확정할 수 없다.

최종 SHA, CI 실행, 실행 건수·실패·skip, 테스트 ID와 PASS/FAIL/NOT_RUN을 #68/#161에 기록한다. 일반 CI의 테스트 환경과 실제 공급자·DEV 결과를 혼합하지 않는다. 원본 XML과 로그는 승인된 경로에만 보존하며 쿠키·헤더·토큰·금융/프롬프트 원문을 게시하지 않는다. 실제 실행 증거 확보 전 #68을 닫지 않는다.
