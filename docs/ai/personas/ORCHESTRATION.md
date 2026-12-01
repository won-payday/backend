# 호출 순서와 재분석

## 기본 호출 (10회, 질문/계산 없는 경우)
1. 백엔드: 고객·급여·계약·거래·조회 상태 확인. 거래 분류/중복 처리 및 계산, 공통 context 생성.
2. COMMON ANALYZE 1회: 입출금·대출·저축투자 한 응답. 질문과 계산 요청 해결 전 READY 금지.
3. PUDDING/WIBI/DUJI PREPARE 각 1회(병렬 가능): 동일 GLOBAL fact_pack, 자기 private_answers 및 local_context만. 상대 초안 금지. 필요한 후보 계산은 백엔드. preferred 및 최대 2개 대체 후보 검증.
4. RESPOND 각 1회: 세 친구의 첫 공개 입장과 public_candidates에 투영한 공개 정보만 전달. 상대 후보 원문·개인 답변·계산 세부 금지. 모든 캐릭터는 같은 첫 입장 묶음을 받아 순서 편향을 줄인다(구현 제안). 상대 비공개 원문/내부 추론 전송 금지. 새 사실 필요 시 준비로 돌아감.
5. FINALIZE 각 1회: 상대 공개 응답 및 자기 permitted_candidate_ids만 사용. KEEP/CHANGE/NO_VALID_CANDIDATE. 서버가 공개 발언 순서와 ID 생성. 별도 총괄 호출 없음.
6. COMPARE: 모델 호출 아님. 서버가 각 최종 후보를 다시 검증하고 선택 가능 여부 반환. 고객 선택 시 원안 보존, 확정 후에만 실행 항목 생성.
7. USER_EDIT 및 EXECUTION_RECHECK: 필요한 경우 별도 COMMON 호출. 계산값은 서버가 먼저 생성·검증. 실행 승인은 고객 및 거래 결과로만.

## 상태와 권한
- 모델 status READY, NEEDS_INPUT, NEEDS_CALCULATION, NEEDS_REANALYSIS, BLOCKED, FAILED. READY + result 필수, questions/calculation_requests는 빈 배열. 다른 상태의 null result 허용. 필요한 요청 누락/상충은 서버가 BLOCKED/FAILED 처리. 공급자 파싱 실패는 제한적 재시도 후 FAILED, 금융조건 오류는 계산/확인으로 분리.
- 질문은 ANALYZE/PREPARE만. 한 논점씩 표시. FACT / GLOBAL_CONSTRAINT는 고객 전체 적용 확인 후 새 revision, 기존 후보 무효화; LOCAL_PREFERENCE/LOCAL_CONDITION은 owner_agent 단독 접근, 로컬 조건은 scenario_id별 계산. SKIP은 미확인, 0 아님. 서버가 question ID·소유권·중복 답변·옵션 ID 검증.
- 계산 요청은 kind allowlist, 요청 ID, 입력 토큰·금액·일정·snapshot/version 대조. 미지원 요청/견적 부재를 임의 근사하지 않음. 응답 VERIFIED/CONDITIONAL/UNKNOWN/REJECTED는 서버만 생성. READY 출력의 수치 및 근거를 검증값과 대조.
- 공통 fact_pack에 로컬 조건·시나리오·옵션·근거를 섞지 않는다. local_context.owner_agent와 계산 접근 권한을 검사한다. 공통 조건 변경: 같은 plan 내 새 revision/fact_pack_version 및 일관된 snapshot, 이전 후보로 선택 금지. 수정 비교는 최초 선택 원안 불변, 동일 기준시점 재평가. 완료 거래 재실행 금지.
- FINALIZE는 허용된 동일 캐릭터/동일 run·revision의 VALID 후보 ID만, 변경 이유 필수. 3개가 같은 결과여도 정상. 검증 실패한 캐릭터 결과는 선택 불가 및 이유 표시.
- 발표문 숫자도 백엔드 확인 결과와 대조. 개인정보·원문 답변·모델 추론·실행 권한/비밀값 외부 전송 및 로그 금지.

## 사용자 화면과 내부 호출 구분
호출 횟수 10은 기획 명시값. OPENING/RESPONSE/FINAL 공개 발언 각각 3개(9개 표시)는 설계 제안, 확정 전. 프론트는 배열과 sequence_no로 처리하고 6 또는 9 하드코딩 금지. 응답 대상은 여러 공개 발언 가능. ERD v2.1 ai_meeting_message.reply_to_message_id는 단일 FK이므로 복수 응답의 저장 방식은 팀 결정 필요.

## 기존 코드 연결
현재 PromptLoader.loadWithCommon()은 v3 공통 프롬프트를 자동 합성하므로 새 경로에서 호출 금지. 원문 00/05 확보 후 v4 공통+역할(+회의) 조립 별도 구현. 현재 00/05는 미등록. 프롬프트가 누락되면 실제 호출 차단. 기존 01~04만 실행 완료로 오인 금지. 모델·타임아웃·재시도/질문/계산 횟수 제한, 최종 공개 발언 수와 부분 결과 정책은 DECISIONS.md 참조.
