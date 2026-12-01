# 호출 및 상태 계약

## 기본 경로 (13회, 질문·CALC·재시도 제외)
| 순서 | 등록 키 | 처리 |
| --- | --- | --- |
| 1 | common.analyze | 원천 자료를 읽고 검증된 FACT_PACK 확정 |
| 2~4 | pudding.prepare, wibee.prepare, dooji.prepare | 독립 병렬. 역할별 QUESTION/CALC 재개 또는 PLAN 하나 |
| 서버 | 모델 호출 없음 | 세 PLAN 모두 동일 run/data_version 및 VALID, 원금 전체·필수 의무·날짜별 잔액·한도·중복·견적 검증 후 불변 읽기 전용 공개 카드 생성 |
| 5~7 | 각 역할 open | 랜덤 좌석 순 소개 3회, 90자 이내 |
| 8~13 | challenge/reply | 위비부터 왼쪽 순서의 지적자, 오른쪽 친구 지목·즉답 3쌍. 각 60~120자, 3~4줄 |
| 이후 | common.compare | 고객이 직접 수정한 경우만 서버 계산 결과를 설명; 13회에 포함하지 않음 |

좌석 순 배열을 OPEN 순서로 정하고 오른쪽/왼쪽의 방향을 서버에서 하나로 정의한다. 예시 clockwise=[pudding,wibee,dooji], 오른쪽=다음 인덱스(순환), 왼쪽=이전. 발언: 1 푸딩 OPEN, 2 위비 OPEN, 3 두지 OPEN, 4 위비 CHALLENGE(3), 5 두지 REPLY(4), 6 푸딩 CHALLENGE(2), 7 위비 REPLY(6), 8 두지 CHALLENGE(1), 9 푸딩 REPLY(8). 이 좌석 정의는 구현 제안이며 실제 화면 좌석과 일치시키고 모든 6개 순열을 검증한다.

## 검증·재개·실패
- QUESTION은 ANALYZE/PREPARE만. 고객 질문은 한 화면에 한 개, 질문 ID와 역할을 서버가 검증. 원문 네 조건 충족 시에만 질문하고, 질문 0개도 정상이다. SKIP은 null(0 아님). 공통 사실/전체 조건 변경 시 data_version 상승, 기존 모든 영향받은 결과 무효화; 개인 조건은 해당 역할에만 전달. CALC는 원문의 operation/inputs/evidence_ids를 허용 작업 및 입력별 계약과 대조하고 서버 내부 계산 요청으로 변환하기 전에 대상·금액·날짜·근거를 확인해 동일 역할로 재개. 같은 계산을 모델에서 새로 만들지 않음.
- 세 안이 모두 VALID일 때만 meeting_id·좌석·plan_ref/version을 부여하고 스냅샷 고정. 하나라도 실패·보류·조건 미검증이면 회의/선택 모두 보류. 해당 준비 역할만 필요한 입력으로 재시도, 동일 결과는 정상. 필수 부족액 또는 실패 원인을 고객에게 안내.
- 발언 요청은 서버가 정한 stage/role/turn_no/대상만. OPEN responds_to=null; CHALLENGE는 상대 OPEN의 서버 발언 ID; REPLY는 직전 CHALLENGE의 서버 발언 ID(내부 턴 번호와 별개). 공개 카드와 허용 근거만 전달. 개인 답 원문·다른 원본 후보·내부 추론 제외. 길이 및 근거 ID·발언의 금액/일정/조건 검사. 계획 변경 필드가 있는 JSON은 형식 오류로 거절. 잘못된 발언만 재생성하며 실패 반복 시 검증 카드 기반 기본 대사를 서버가 생성한다(LLM 성공으로 표시하지 않음).
- meeting_id + turn_no + data_version 키로 세션에서 원자적으로 한 번만 확정, 같은 턴 재시도는 기존 결과 사용. 다음 턴은 선행 턴 확정 후에만 시작. 다시 보기에는 같은 좌석/카드/확정 기록을 읽고 LLM을 호출하지 않는다. 새 사실 발견 시 기존 회의 INVALIDATED, 새 분석 버전. 오래된 응답/질문/선택은 거절.
- 세션은 현재 배분 진행 중(선택/수정 비교 포함)에만 유지한다. 종료·만료 이후 분석 내용이나 미선택 후보 복구를 약속하지 않는다. 재시작/다중 WAS의 세션 저장소·TTL은 #65/infra에서 결정. 영구 분석 이력 DB를 대안으로 자동 채택하지 않는다.
- 선택은 서버 조회·검증, 같은 급여별 마지막 선택안 저장. 수정 미리보기는 저장하지 않고 적용할 때만 갱신. 실행 성공 이력이 있거나 실행 결과가 아직 미확인(PENDING/UNKNOWN)인 계획은 단순 교체 금지(보호 제안: 미실행 잔여 항목 재검토만, 기존 성공 거래는 불변). 승인 이후 교체는 승인 무효화·재승인 정책 별도 구현. 선택/수정/승인은 금융 실행 완료가 아니다.

## 발송 전 계약 검증
- 생활비 예측 정책 또는 검증값이 없으면 AI가 추정하지 않는다. 백엔드 CALC를 요청하거나 UNKNOWN/BLOCKED로 응답한다. 동일 예정 거래 ID·원천 ID는 한 번만 반영하고 기존 확보액을 신규 배정액과 중복 합산하지 않는다.
- 같은 질문의 option_id는 고유해야 한다. 답변은 저장된 질문 ID·범위·소유 역할·허용 입력 방식·선택지와 일치해야 한다. DIRECT_AMOUNT는 0 이상의 정수(0 허용), SKIP은 금액/옵션 null 및 동의 아님. 옵션 금액은 서버의 질문 기록을 기준으로 읽는다.
- PREPARE 요청 봉투의 run_id/data_version/role, payload.context, fact_pack.context, 계산 context와 local_context의 소유자가 일치해야 한다. 공통 답변은 FACT/GLOBAL_CONSTRAINT만. 공개 카드·근거는 서버 허용 투영만 사용하고 private_answers/local_context 원문 또는 그 재서술을 노출하지 않는다.
- 각 좌석에는 역할 하나씩. REPLY의 responds_to=turn_no-1, referenced_speech.turn_no=responds_to, CHALLENGE 참조는 지목된 상대 OPEN. 모든 요청은 세션에 확정된 카드·좌석·발언과 대조한다. COMPLETE는 9개의 올바른 순서의 발언을 요구한다. VALID는 서버 검증 ID와 차단 사유 없음이 필요하다. 구조 검증과 실제 금융 검산은 별개다.

> 팀 ZIP 원문 반영: 모델 I/O는 [TEAM_SOURCE_CONTRACT](TEAM_SOURCE_CONTRACT.md)를 우선한다. 기존 내부 turn_no 검증은 서버 발언 ID와 매핑한다. 프론트도 좌석 배열 다음 칸=오른쪽, 이전 칸=왼쪽으로 표시한다. 질문은 원문 네 조건을 충족할 때만 한다. 질문 0개 정상.
