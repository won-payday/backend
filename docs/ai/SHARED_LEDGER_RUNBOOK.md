# 발표 공유 AI 장부 운영 절차

#215 스키마 및 #216 정책 검증 통과 후 적용한다. 이 절차는 운영 실행 승인 자체가 아니다.

1. 운영 DB primary 식별, 백업 및 복원 검증, 행사 중 DB 복원 금지에 대한 운영 승인 확보.
2. 승인된 별도 DDL 절차에서 presentation_ai_ledger(event_id UUID PRIMARY KEY, records TEXT NOT NULL) 존재 및 타입 확인. 두 WAS는 동일 primary를 사용한다.
3. 두 WAS에 동일한 승인 policy.properties 배치. event는 judge event와 동일, enabled=true, expiresAt은 행사 종료 이하의 UTC 초 단위(Z). 동적 심사위원 전용은 owners= (빈 값). 모든 사용자/전체 요청·호출·토큰·비용·동시성 상한 및 예약량을 승인한다. 공급자/model/outputTokens는 WAS 설정과 동일해야 한다. 비밀값은 정책 파일에 포함하지 않는다.
4. 로컬에서 python3 scripts/prepare_shared_ai_ledger.py /absolute/path/policy.properties 실행. 출력 event와 header를 검토한다. 이 도구는 DB에 접속하지 않는다. 두 WAS 파일에서 같은 헤더가 생성되어야 한다.
5. 승인된 primary 접속 세션에서 아래 예시의 psql 변수 event/header를 출력값으로 설정하고 승인된 DB identity를 독립 확인한다. 기존 행을 수정하거나 삭제하지 않는다.

```sql
BEGIN;
SET LOCAL lock_timeout = '1s';
-- psql 변수 event/header는 검토된 출력값만 사용
INSERT INTO public.presentation_ai_ledger(event_id, records)
VALUES (:'event'::uuid, :'header' || chr(10));
COMMIT;
```

중복 행사 UUID는 PK 오류로 종료된다. ON CONFLICT UPDATE, TRUNCATE, DELETE 및 자동 초기화 금지.
6. WAS app.ai.presentation.shared-ledger=true, app.ai.presentation.mode=presentation, app.ai.presentation.directory=승인 파일 절대 경로, app.ai.presentation.output-tokens=승인 상한 설정. 실제 AI 공급자 키는 별도 비밀관리 경로. judge 행사 설정 및 등록표 승인 선행. 환경 변수는 AI_PRESENTATION_SHARED_LEDGER=true, AI_PRESENTATION_BUDGET_DIR, AI_PRESENTATION_OUTPUT_TOKENS를 사용한다. 두 WAS 모두 동일하게 주입하고 실제 배포에서 확인한다.
7. 양쪽 WAS에서 동일 정책과 행사로 제한 검증. 초기화 후 기존 장부 헤더 변경 금지. 정책 변경/권한 회수는 운영자 승인 후 실제 호출을 정지하고 새 행사 여부를 결정한다.
8. DB 장애, 정책 불일치, 미확인 사용량 또는 비동기 replica 승격 시 AI 호출 중지. 사용량이 보존되었다는 근거 없이 장부 재생성 금지.

본 도구는 운영 DB 변경을 수행하지 않으며 실제 배포·공급자 호출은 검증하지 않았다.
