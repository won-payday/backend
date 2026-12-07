# 페이데이 최종 제출본 정합화 (#64)

> 12/07 확인 기준선. 최종 촬영 SHA/이미지 확정 및 실제 DEV/Android·Gemini 인수와 구분한다. [#64](https://github.com/won-payday/backend/issues/64) · [#161](https://github.com/won-payday/backend/issues/161).

## 확인 기준선

| 구분 | 상태 및 근거 |
|---|---|
| BE | [fce563e](https://github.com/won-payday/backend/commit/fce563eab8c099d087acb7fe16d8f46c2c07ec45), #160/#163/#164 포함, [push CI PASS](https://github.com/won-payday/backend/actions/runs/47848643953) |
| FE | [39b151f](https://github.com/won-payday/frontend/commit/39b151f1b308623d6eb8483faf241ac670e532cf) 공통 auth/client 쿠키·Bearer 분기, 세션/로그아웃 구현 확인; 실제 통합 별도 |
| Infra | [8b05732](https://github.com/won-payday/infra/commit/8b05732dd3057ab9d50379ee3c650658b5e1020b), 실제 배포 확인은 #70/#161. #165 운영 문서 PR 별도 |
| #150 | Draft baa39d3, registry false. 채택·재승인/실모델/금융/보안 검증 전 미병합 유지. 현행 계약과 혼용 금지 |
| #162 | OPEN 459ad3f, 보안 회귀 및 최종 검사 #68 |
| #58 | #163 head ad68977 [JPA 필수 42건](https://github.com/won-payday/backend/actions/runs/47844257308), [날짜별 5×6건](https://github.com/won-payday/backend/actions/runs/47844257188) 검증 단계 PASS. 머지 SHA 436195d 일반 CI PASS. 개별 stdout/XML 미확보. 최종 SHA 금융 검산 및 팀 P02~P05 원천·질문 기대값 별도 |
| #120/#121 | #127/#128 Gemini 공급자 기반 병합. 최종 승인 동일 SHA에서 실제 호출·성공률/시간/토큰/비용·전송 승인 증빙 필요. 내부망 LLM 실구축/규제 인증은 범위 외 |
| #70/#161 | 승인 archive/DB/배포 digest/HTTPS·Android·실제 모델 및 D0~D9 인수는 미확인. CI PASS를 실환경 PASS로 확대 금지 |

## 12/08 약관 계약 산출물 후속

- BE 기준 [`2c3fd0e`](https://github.com/won-payday/backend/commit/2c3fd0eefc1bdea1d6285550796bffbed9706bde), #169 병합 및 [일반 push CI 성공](https://github.com/won-payday/backend/actions/runs/47880029486). #169 PR head [`df79e91`](https://github.com/won-payday/backend/commit/df79e915c4854b2622aa8e6610492db90a523e5c)의 [격리 PostgreSQL](https://github.com/won-payday/backend/actions/runs/47877623582/job/146833678626) 기존 동의 44/44 및 신규 약관 7/7 통과. 이전 기준선은 이력이다.
- API-41/42/43 원문·서비스 동의/철회·현재 상태, API-02 문서 해시 및 신규 ON 409 TERMS_DOCUMENT_CHANGED 계약 반영. 로그인 후 열람·동의 확정. 신규 계약 기본 OFF, 문안·운영 승인 및 실제 FE/DEV 검증 별도. DB 스키마 변경 없음.
- 정식 시연 공급자 목표는 OpenAI GPT, 현재 등록표 OpenAI 승인 없음. #120에서 별도 승인·실호출/운영 확인. Gemini 과거 검증 기록과 혼용 금지. #170은 동의 철회 후 알림 경계 후속 검증(미재현).

## 개발 산출물 계약

| 산출물 | 현행 기준 |
|---|---|
| API | [OpenAPI](api/openapi.yaml) 및 [카탈로그](api/API_CATALOG.json) 42 operation(기관 전용 1 포함), 114 component schema/89 선별 모델. 숨김 운영자 경로 제외, API-06 폐기. 39~43은 문서 ID 제안 |
| 인증 | [브라우저 인증](api/BROWSER_SESSION.md) #160: 같은 출처 HTTPS Cookie/Bearer, session/logout, 의도 헤더, 기존 기관 전용 인증. #162 강화는 별도. 실제 Springdoc 및 DEV 응답 대조 필요 |
| 급여·설정 | [FE 가이드](api/FRONTEND_GUIDE.md) API-13 includeRecommendation 기본 false, 기존 급여 전용 opt-in, 잠정 20만원. API-38 저장값 조회, false/null/실패 구분. API-07 쓰기 유지 |
| DB | [ERD](erd/v2.1/ERD.md), [사전](erd/v2.1/DATA_DICTIONARY.md), [모델](erd/v2.1/schema_model.json), [참고 SQL](erd/v2.1/schema.sql): 42개 테이블 / 666개 컬럼; 단일 FK 114개 + 복합 FK 12개, CHECK 231개, UNIQUE 54개, 명시적 인덱스 15개(일반 13, 부분 UNIQUE 2). 정식 설계 승인 및 공유 DEV 실측 미확인. 참고 DDL 직접 실행 금지 |
| AI | [AI 계약](ai/personas-v5/README.md), [등록표](../src/main/resources/prompts/personas-v5/registry.json). 현행 운영 registry true, Gemini 승인 모델 목록; WAS 기본 OFF/승인·실제 호출 별도. Java 검산, 세 VALID/첫 발표 3개, 요청형 의견 재사용. 정상 7/19회 목표와 #150 후보 구분. 원문·서버 부록 및 검증기는 이 작업에서 변경하지 않음 |
| 개인정보 | [회사명 표시](api/PAYROLL_SETTINGS_PRIVACY.md): 본인 설정 복원, 토큰과 별도, 기존 null 보존, AI/로그 비전달. 보존/파기 팀 승인 및 #68 최종 검증 대기 |
| 독립 검산 | [최신 fixture](../src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json) P01 입금 320만, 사용 10만, 기타 입금 제외, 선택 상한 310만, 필수 205만, 여유 105만. 부분 300만이면 여유 95만·미배분 10만. [검증 체크리스트](ai/FINAL_VERIFICATION_CHECKLIST.md). 이전 58건과 구정책 보존 |
| 아키텍처 | [README](../README.md) 설계 그림, [공급자 전환](architecture/LLM_PORTABILITY.md). 계층·Gateway·DB 임시 세션/영구 계획·Java 검산 유지. 실제 PRD/이중화/부하/복구 성과와 목표 설계 구분 |

## 팀 산출물 확인 및 전달

팀 12/03 기획 본문, 단계별 기능 명세 및 API·아키텍처·DB·테스트 시트의 관련 범위를 확인했다. 최신 제공 ZIP/HTML 및 첨부 전체 재대조, 최종 팀 승인 원천은 별도 미확인. 내부 원본 링크는 GitHub에 게시하지 않는다.

- API 명세: API-33~38 및 session/logout, 브라우저 인증, 급여 잔여/권장, 실제 구현과 승인/DEV 경계. 39~43 번호 합의 필요. API-41~43 및 API-02/42 409 약관 계약·로그인 후 동의 추가; 팀 시트 최종 대조 별도.
- DB 설계/명세: 기존 39/641 대신 현행 42/666. 미배분액/알림 3테이블/회사명 컬럼 및 제약 대조, 실제 DB 변경 승인 별도.
- 아키텍처: HTTPS 동일 출처 Gateway, 승인 모델 설정, 실제 DEV/PRD와 목표 분리. 인프라 담당 확인.
- 테스트: 기존 성공 이력/고정 TC 번호 보존, 최신 독립 fixture 및 CI 링크 추가. 실제 실행 미완료는 미실행 유지.
- PM: 최신 F01/F06/F10/F11/F18/F20/F24 정책, 기존 색상 평가·이전 9턴·과거 시나리오·월급 외 재원 문구 정정 여부, 20만원 임시 기준, P02~P05 원천 및 #150 채택, 회사명 보존 정책 확인.
- FE 일괄 전달 준비: 신영 — Cookie/Bearer, 세션 복원/로그아웃·401/503·캐시/계정 전환; 은비 — API-38 저장값/false/null·조회 실패, 기존 급여 권장과 신규 입금 배너 구분, 대시보드 집계; 낙준 — API-13/14 잔여 원금, 질문·선택 의견·원안 수정 비교·적용/실행, #150 미병합 계약 제외; 루비 — 동일 출처 HTTPS, 승인된 DB·이미지·모델 설정/복구.

## 종료 게이트

문서 PR 및 팀 개발 산출물 정리, PM/FE 최종 일괄 전달과 #58/#68/#120/#121/#70/#161 결과를 최종 SHA 기준으로 재대조한다. 실제 미수행 검증·정식 정책 승인 전 #64 종료 금지.
