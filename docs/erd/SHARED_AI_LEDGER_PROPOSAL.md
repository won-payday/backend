# 공유 발표 AI 장부 — 검토안

#213에 의존하는 미승인 DB 설계 초안. 운영 적용 금지, 리뷰 및 스키마 검증 선행.

| 테이블 | 컬럼 | 타입 | 제약 |
|---|---|---|---|
| presentation_ai_ledger | event_id | UUID | PK, NOT NULL |
| presentation_ai_ledger | records | TEXT | NOT NULL |

행사별 단일 행의 append-only 논리 기록(R/A/D/S)을 기존 파서로 재생한다.
예약과 완료는 REQUIRES_NEW 및 SELECT FOR UPDATE로 직렬화한다.
비정상 사용량의 S 기록은 커밋 후 예외를 발생시킨다.
공통 QR 행사 UUID가 일치할 때 기존 JudgeAccessService의 계정 검증을 사용한다.
기존 일반 행사의 allowlist를 유지한다.

두 WAS의 정책 파일, 행사 UUID, 모델, 상한은 동일해야 한다.
app.ai.presentation.shared-ledger=true 및 기존 presentation 모드와 승인 정책이 필요하다.
행사 장부는 승인된 운영 절차로 사전 생성하고 초기 records는 PAYDAY-AI-BUDGET-V1 <행사 UUID> 및 LF 한 개로 설정한다.
행사 도중 금융 DB 복원, 장부 삭제/초기화 금지. 장부 독립 백업 및 정책 파일 변경 통제가 필요하다.
DB 연결은 동일 primary를 사용해야 하며 비동기 복제본 승격 시 예약 기록 유실 여부를 확인하기 전 호출을 중단한다.

ERD·데이터 사전·schema_model·참고 DDL 반영. 미완료: 고정 스키마 검증기 반영, 동시성 통합 테스트, 운영 설정 대조.
