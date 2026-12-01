# API v0.2 리뷰 — 확정 사항과 남은 합의

> [12/01 최종 기획안](https://app.notion.com/p/2026-12-01-4293c9cbb5a480829c85ce07a0053841)의 히스토리 이후 본문, [ERD v2.1 저장 계약](https://github.com/won-payday/backend/blob/develop/docs/erd/v2.1/STORAGE_CONTRACT.md) (#48), [AI v5 계약](https://github.com/won-payday/backend/blob/develop/docs/ai/personas-v5/README.md) (#52). 실제 API·DB 구현 또는 최종 승인이 완료되었다는 의미가 아니다.

## 1. 이미 결정된 서비스 정책

| 항목 | 팀 기준 |
| --- | --- |
| 로그인 | ID + 비밀번호, 이메일 로그인 제외 |
| 기관 연결 | 은행·카드·증권 세 기관 모두 현재 유효한 동의/연결 필수 |
| 자산 구성 | 목표 점수 입력/비교 제외, 현재 구성 지표 유지 |
| 금융 계산 | Java에서 계산·검증. AI는 판단·비교·설명. 동일 기간·세후 비교 및 미확인 값 구분 |
| 회의 | 세 안이 모두 검증되어야 회의 시작. 기본 13회 호출, 읽기 전용 9턴. OPENING 90자 이하, 질문/즉답 60~120자 및 3~4줄. 역할 PUDDING/WIBEE/DOOJI. 일부 후보만 선택 금지 |
| 분석 저장 | PostgreSQL 임시 세션. 같은 급여당 한 행. 적용·취소·만료 시 삭제 |
| 계획 저장 | 급여별 마지막 적용안과 승인·실행 근거만 영구 보관. 적용·승인·실행 분리 |
| 재적용·실행 | 기존 성공·부분 성공/처리 중/결과 미확인/재원 의존성 계획 전체 재적용 금지. 완료 금액 재실행 금지 |
| 시연 | 기존 P01~P05와 58건 독립 기대값 유지. 기획 설명용 금액으로 덮어쓰지 않음. 증권계좌 입금까지만 모의 실행 |

기존 AI v4/이전 API의 목표 설정, 선택 기관 거절 후 분석 진행, 6개 또는 9개 회의 선택, 일부 후보만 선택, 과거 원안 영구 저장은 현재 기준이 아니다.

## 2. 프론트·백엔드가 합의할 REST 제안

| 안건 | 보완된 제안 | 합의할 내용 |
| --- | --- | --- |
| API-20 수정 비교 | 201 Impact 즉시 반환 대신 202 Run + API-16 조회 | 로딩·실패 UX 및 비동기 응답 채택 |
| API-30 최종 적용 | POST /runs/{runId}/apply, 선택 또는 미리보기 검증 후 영구 계획 반환 | 경로·필드, 적용 버튼, 응답 유실 재전송 |
| API-31 취소 | DELETE /runs/{runId}, 임시 자료만 삭제 | 나가기/취소 안내와 만료 시 다시 시작 UX |
| ID와 버전 | 적용 전 POST /runs 및 /runs/{runId}/start·selection·revisions·apply, 적용 후 /plans/{planId} 전용. Session.planVersion 최초 0, Plan.version 최초 1 | FE 상태 분리 및 이전 요청 폐기 |
| 질문·후보 | 현재 질문 1개, 세 안 모두 VALID 및 9턴 완료 후 비교 | 질문·추가 계산·재시도 횟수/시간, 실패·재선택 UX |
| 승인·실행 | API-27 최신 견적 확인 → confirmedQuotes[]로 승인, 영구 항목 lineId, 요청액 전액 실행 가능한 READY 토큰, 필요 시 동일 계획 미실행액 재승인 | 조건 변경 안내, 기존 실행 조회 및 남은 금액 표시 |
| 대시보드 | 추가 여유금은 Home 응답·생활비 합계에서 제외 (구현-24) | UI에서 별도 표시하지 않음 |

**추천:** 시연 성공 흐름은 [contract-success.json](examples/contract-success.json)을 사용해 연결 구조를 검토한다. 이는 실제 금융 계산이나 P01 실행 성공의 근거가 아니다. 위 REST 경로·필드는 합의 전 검토안이며, 기획 확정 정책과 구분한다.

## 3. 구현 전 개발 담당 확인

| 담당 영역 | 남은 확인 |
| --- | --- |
| 금융정보 동의 | 기관별 실제 scope 코드·약관 유효기간·동의 변경 감사 이력·syncId 조회 그룹 영속화. 조회 실패와 미보유 구분 |
| 금융 계산 | 상품 약정·최근 급여주기 생활비 예측·비교 종료일·세금 조건 및 독립 기대값 일치 |
| 세션 | 유휴 TTL 30분, 최대 2시간, 청소 60초, 작업 lease 180초 초기 제안 실측. 동일 세션/버전, 만료·취소·다중 WAS·응답 유실 검증 |
| 승인·실행 | 확인 토큰 TTL 5분, 실행 복구 120초/30초 초기 제안 검증. 승인·실행 원자성, 중복 키, 결과 미확인 및 복구 테스트 |
| 원본/산출물 | #52의 팀 ZIP 15개 파일 및 입력 MD 대조 결과 참조. 최신 Notion 첨부 HTML은 별도 재대조 필요. Google Sheets는 현재 개정 REST 검토안과 다시 대조·합의 후 갱신 |
| 실제 계약 | Spring Controller/DTO, ErrorCode, Swagger, DB, FE 호출 및 통합 검증(#65) |

## 4. 머지 전 확인할 사항

- [ ] API-14/15/19/20/30/31 경로·ID·버전·오류 계약을 FE/BE 담당과 확인했다.
- [ ] GitHub 명세와 산출물 시트의 차이를 확인하고 반영 범위를 합의했다.
- [ ] 리뷰 지적을 다시 확인하고 필요한 CI 및 리뷰 승인을 확인했다.

[API 공통 규칙](API_RULES.md) · [프론트 연동 가이드](FRONTEND_GUIDE.md) · [ERD #48](https://github.com/won-payday/backend/pull/48) · [AI #52](https://github.com/won-payday/backend/pull/52) · [통합 #65](https://github.com/won-payday/backend/pull/65)
