> **최신 기준은 [v5 최종 기획 검토안](personas-v5/README.md)입니다.** 아래 내용은 이전 계약의 보존본입니다. 기존 10회/RESPOND/FINALIZE·목표 점수·분석 이력 저장 규칙은 신규 구현에 사용하지 않습니다. 첨부 원문 대조 전 실제 호출 금지.

> **이전 v3 설계 문서입니다.** 12/01 최신 기획·계산 책임은 [성향별 AI v4 검토안](personas/README.md)을 참조하세요. 아래는 기존 이력이며 신규 구현 기준이 아닙니다.

# AI 호출 및 재분석 구현 가이드 (제안)

## 사용 순서
1. 실제 급여/사용자/가용액 확인 및 금융 조회 상태 저장. 동일 snapshot의 비식별 입력 DTO 준비. schema 검사 및 원문 개인정보 제거.
2. 공통 프롬프트 + 역할별 프롬프트 + 해당 출력 schema(서버가 제공하는 데이터 형식 규칙)를 합성. 입력 JSON은 별도 사용자 메시지로 전달하고 거래 설명/응답을 신뢰하지 않는 데이터로 취급한다. JSON 이외 텍스트/명령 무시, 외부 도구·금융 실행 권한 없음.
3. 입출금, 대출, 저축·투자 호출은 병렬 가능(분야별 구조 제안). 대출 조회 완전 성공 및 상환할 원금/미납 없음 확인 시 서버가 LOAN NOT_APPLICABLE을 구성하고 호출 생략. FAILED/PARTIAL은 미보유 아님.
4. 응답 문자열을 엄격하게 JSON 파싱, 역할별 schema 및 DTO 검증, 동일 snapshot/revision 및 근거 ID 대조. 파싱 실패를 금융전략 재분석과 구분. 공급자 구조화 출력 지원 여부/JSON Schema subset 확인 전에는 전체 schema 직접 전송을 가정하지 않는다. 로컬 검증기 적용 또는 DTO/명시적 검사 구현 필요; 의존성 추가는 팀 승인.
5. 총괄 AI 호출. 질문은 한 번에 한 논점; 서버가 questionKey로 중복 방지. 질문 답변/스킵으로 새 revision. 고객 수정은 USER_EDIT 모드, 기존 최초 추천안 보존, 장기 목표는 불변.
6. reanalysisRequests의 targetAgent를 allowlist로 검사 후 해당 역할만 재호출하고 총괄 결과 다시 생성. 동일 고객 입력 최대 1라운드 제안(무한 반복 금지). 실패하면 조건부/보류; 별도 금융 계산 엔진 없음.
7. 서버가 결과의 배분 원금/합계/계좌별 가용액/기한/한도/견적/소유권/동일 후보 중복 선택을 검사. 실제 금융 효과는 독립 기대값과 비교해야 하며 LLM 자기 검산만으로 확정하지 않는다.
8. API #50의 202+폴링 제안에 따라 run 상태 기록 및 최신 결과 반환. 고객 확정 후에만 allocation_item 생성. 실행 전 재확인 및 고객 승인/멱등 키 확인 후 모의 실행; 확정 run 보존.

## 기존 공통 코드와 연결
PR #38에 PromptLoader.loadWithCommon 및 LlmClient.generate(String,String)가 존재한다. 아래는 구현 방향 예시이며 현재 등록되는 Java 코드가 아니다.
```java
String rules = promptLoader.loadWithCommon("cashflow/system.md");
// 출력 schema 규칙을 함께 제공. 상대 참조를 서버에서 해석/전개할 수 있어야 함.
String system = rules + "\n\n" + outputContractInstructions;
String response = llmClient.generate(system, inputJson);
// 엄격 JSON 파싱 -> 역할별 schema/DTO 검사 -> 구조적 무결성 검사
```
모델/API 키는 PR #38 환경 계약에 따름. 실제 모델 호출이나 키 조회는 하지 않았다. 키·프롬프트/응답 원문 및 고객 데이터 로그 금지.

## 테스트
- shape/invalid JSON 예시로 구조 검사. 공식 validator와 Java DTO 테스트 추가.
- 테스트 페르소나의 독립 검산 기대값을 사용해 금융 판단/계산을 비교. 이번 shape 예시는 정답 아님.
- 조회 실패 vs 성공 0건, 중복 거래, 예약금, 적금 인정 실적, 금액·날짜별 상환 견적, 원금 합계, 이전 revision, 질문 스킵, 부분 실행/중복 실행, 잘못된 ID를 필수 테스트.
- 실제 모델 호출/응답시간·재시작 복구·DEV 환경은 승인된 합성 데이터와 팀 키로 후속 검증.
