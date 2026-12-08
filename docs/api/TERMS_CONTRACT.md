# #139 네 가지 약관 원문 및 동의 계약

상태: 구현 검토 · 기본 OFF · 실제 DEV 미검증. F02의 서비스 자체 이용약관과 세 기관 모의 금융정보 동의를 분리한다. 정식 시연은 OpenAI GPT. 교육용 합성 데이터, 실제 금융기관 연결·거래 없음. 24시간과 종료 후 7일 정리안은 승인값이 아니며 자동 삭제·실제 고객센터/영업점 철회를 약속하지 않는다.

## 활성화 및 호환성

- 기존 모의 조회 정책과 `demo-v1` 계약 그대로(기본 APP_MYDATA_TERMS_CONTRACT_ENABLED=false). 기존 API-02 요청·응답/지문 및 세 기관 조회 입력 유지.
- 신규 계약 사용 전 승인된 네 문안, 동의 효력과 정보 보유/파기 정책, 운영 문의·철회 경로, FE/BE 동일 버전 확정. `APP_MYDATA_TERMS_CONTRACT_ENABLED=true`, 기존 모의 조회 enabled=true, `APP_MYDATA_MOCK_TERMS_VERSION=demo-v2`, 기존 유효기간 변수에 승인된 양수 초 값(최대 31536000). 불일치 설정은 기동 거절. 86400은 CI 예시값.
- **정식 시연 운영 체크 — #120:** 약관 모듈은 원문·버전·해시·동의 효력만 검증한다. 실제 모델 승인과 호출 차단은 기존 AI 모듈(LlmConfiguration.ApprovedClient 및 등록표)에 맡기며 WAS 기동 조건을 중복 추가하지 않는다. 실제 시연 전 운영 담당자는 약관의 GPT 안내와 `AI_CHAT_PROVIDER=openai` 및 `OPENAI_MODEL`의 정확한 승인 조합이 일치하는지 확인한다. 현 등록표는 Gemini만 승인되어 있으므로 #120의 GPT 승인·금융/보안 및 실호출 검증·데이터 처리 설정·키/비용 확인·DEV/FE 검증(#70/#161)이 필요하다. **GPT 문안으로 동의받은 환경을 Gemini 호출 환경으로 운영하지 않는다.** 공급자 불일치 확인 및 차단은 배포 전 운영 체크리스트 책임이며 약관 ON 자체의 런타임 검사와 분리한다. AI OFF 상태의 격리 약관 검증은 가능하다. 이 PR은 AI 코드·등록표·키·승인·배포를 변경하지 않는다.
- **기관 명칭·문안 승인 선행:** 현재 우리은행·우리카드·우리투자증권 및 '모의 제3자 제공 동의'는 시연상 역할을 표현한 검토 초안이다. 해당 기관의 명칭·표기 및 법적 동의 형식 사용에 대한 PM/교육 운영자 등 실제 권한 있는 담당자의 확인이 없으므로 공개/실제 배포용 원문으로 확정하지 않는다. 승인 전 ON 금지. 미승인 시 은행/카드/증권 모의 금융정보 연계 동의 등 중립 명칭으로 수정하고 새 버전·해시 및 FE 재동의 계약을 함께 확정한다. 교육용 안내를 실제 금융회사 공식 약관·제3자 제공 사실로 오인시키지 않는다.
- 카탈로그 문서 ID/제목/원문/버전/필수 여부/scope/동의 기간을 함께 해시한다. 변경 시 새 카탈로그 버전으로 관리한다. 기존 demo-v1 원문으로 소급하지 않으며 기존 접수는 그대로 보존한다. 서비스 약관 효력은 해당 문서 버전·해시 및 미철회 기준(시간 만료 없음, 보유기간과 별개인 검토안). 기관 동의는 서버 DB 시각/유효기간으로 만료.
- 활성화 후 과거 v1 증빙은 최신 문서 동의로 자동 인정하지 않는다. OFF로 변경하거나 구 WAS로 롤백하면 신규 증빙과 계약이 다르므로 혼용 금지; 승인된 복구/재동의 절차 필요. 코드 배포와 활성화 분리. DB 변경 SQL 없음.

## 요청 순서 및 API

| 순서 | API | 동작 |
| --- | --- | --- |
| 1 | GET /api/v1/consents/documents | 인증 후 원문 네 개. enforced=false면 검토용, 신규 동의 접수 불가 |
| 2 | POST /api/v1/consents/service-terms | termsVersion, documentHash, accepted=true, Idempotency-Key. 201 접수 영수증 |
| 3 | POST /api/v1/consents | BANK/CARD/SECURITIES 각각 institution, scopes, termsVersion, documentHash, accepted=true. 항목마다 별도 키. 201 |
| 4 | GET /api/v1/consents/status | 현재 효력 네 건, ready, enforced. ACTIVE인 세 기관의 consentId만 선택. ready는 금융정보 조회 완료가 아님 |
| 5 | 기존 API-03/04/05/11 | API-03은 기관 ID 세 개만 전달. 서버에서 서비스 유효 증빙 + 해당 세대 이후 기관별 유효 동의를 검증. 기존 금융 조회·설정/계산 규칙 유지 |

요청 예시(실제 값은 카탈로그 응답 그대로 사용):

```json
{"termsVersion":"demo-v2","documentHash":"<카탈로그의 64자 해시>","accepted":true}
```

서비스 철회는 위 서비스 API에 accepted=false 및 새 키. 기관 철회는 기존 API-02에 해당 기관의 문서/범위와 accepted=false, 새 키. 서비스 새 접수(재동의 포함)는 세 기관의 이전 접수 ID와 완료·임시 분석을 무효화한다. 같은 키·같은 요청은 원래 접수 영수증이며 현재 권한을 되살리지 않는다. 새 키로 동의할 때는 상태 확인 후 필요할 때만 새 접수. 기관 하나 철회는 해당 기관 재동의 및 새 조회 필요. 철회는 금융원천 장애와 분리하여 처리한다. 로그아웃·철회·계정 삭제는 다르다. 이미 성공한 적용/승인/실행 기록 및 본인 과거 기록 조회·정리 경로는 보존하며 신규 금융 조회·분석·승인/실행은 현행 유효 조회 근거가 필요하다.

상태: NOT_ACCEPTED(접수 없음), ACTIVE(현재 유효), REVOKED(철회/거절), EXPIRED(기간 만료), VERSION_CHANGED(문서/해시 불일치), PARTIAL(필수 범위 일부), RECONSENT_REQUIRED(서비스 새 세대 이후 재동의 필요), INVALID(증빙 불일치). 오류 400 COMMON_400(필수 해시 누락·잘못된 형식), 401 인증, 409 CONSENT_REQUIRED/IDEMPOTENCY_CONFLICT/TERMS_DOCUMENT_CHANGED, 422 INVALID_SCOPE(허용되지 않은 범위, 구 계약 버전), 503 비활성/원천 불가. 신규 계약에서 정상 형식의 버전 또는 해시가 현재 원문과 다르면 409 TERMS_DOCUMENT_CHANGED(실제 개정과 임의 해시 변조를 구별한다고 주장하지 않음). FE는 원문/상태 재조회 후 사용자에게 최신 문서를 다시 표시하고 명시적 동의를 받는다. 동의 체크를 자동 복원하거나 새 문서에 같은 키로 자동 재요청하지 않는다. 응답의 접수 당시 active/accepted와 현재 상태 active를 구분한다. 상태 응답은 고객 내부 PK와 원천 자료를 반환하지 않는다.

## 저장 및 보안

기존 `finance_access_request` CONSENT operation의 예약 문서 식별자 SERVICE_TERMS(기관 코드 컬럼, FK 없음)를 사용한다. 실제 기관 enum/finance_connection/consentIds에는 넣지 않는다. 같은 고객의 네 문서는 기존 CONSENT 키 공간 공유. 실제 고객 ID는 인증 주체, 서버 DB 시각·고객 잠금으로 접수. 새로운 기관/서비스 payload는 receipt와 document 공통 문서 원문 스냅샷을 저장한다(실제 개인정보나 금융원천이 아님). 동의 문안/범위/기간의 해시를 지문과 대조. 구 v1 형식 읽기 호환. 기존 기록 수정·삭제 없음. 구/신 증빙의 실제 효력 검증은 별도이며 PostgreSQL 물리 스키마·테이블 수·제약·Seed 변경 없음.

## 검증 및 남은 승인

- 기존 MockMydataPostgresIntegrationTest 44개 유지. 새 TermsPostgresIntegrationTest 7개, CI에서 필수 실행·실패/skip/누락 검사 및 Seed 원상 확인.
- 문서/해시/범위, 구형 지문, 서비스 미동의·잘못된 문서(400/409/422 구분), 4개 정상 및 완료, 철회 후 구 키·ID/완료 증빙 재사용 거절, 원천 장애 철회, 만료, 고객 분리. 기존 AI 모듈의 공급자 승인·호출 차단 테스트 유지(약관의 중복 모델 승인 테스트 2건 제거). PayrollEventServiceTest의 새 생성자 의존성 mock 추가 유지.
- 실제 서버·FE/Android, 공개 체험 정책 및 운영 경로 미확인. 실제 GPT 호출 없음. 로컬 checkout/Gradle/PostgreSQL 미실행(실행 환경의 도구 및 DNS 제한). CI 결과 별도 확인. 사용자 승인 전 활성화 및 데이터 삭제 금지.
