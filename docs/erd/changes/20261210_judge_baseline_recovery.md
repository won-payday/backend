# #248 기존 심사위원 최초 원본 복구 (검토용)

운영 관리자 화면의 NO_BASELINE은 의도된 안전 차단이다. 현재 원장을 최초 원본으로 캡처하거나 계정을 삭제하지 않는다. 승인된 12/10 심사위원 P01~P04 pack만 사용한다. 이 도구는 HTTP/API나 자동 배포 경로에 연결하지 않는다.

## 절차

1. 운영 담당자 승인, 실제 행사 슬롯/로그인/사용자 ID/배정 persona 확인. 일반 J9, 타 행사, 기존 baseline 및 불명확한 계정 제외. 두 WAS와 모든 writer 동일한 reset fence 지원 버전, 활성 registry 및 동시 배포 없음 확인. 운영 백업 및 복원 검증 필수.
2. 운영 백업의 격리 복원 DB(payday_seed_review, PostgreSQL 17)를 준비한다. 12/10 KST의 검토만 허용한다. 운영 DB 이름/접속 정보는 저장소에 기록하지 않는다.
3. 저장소 루트에서 python3 -m unittest discover -s scripts -p test_recover_judge_baseline.py 로 생성기 테스트 실행. 격리 복원본의 실제 대상과 일치하는 합성 예시:

   ```sh
   python3 scripts/recover_judge_baseline.py --owner 91 --login J9ABCDEF12 --persona P02 > /tmp/judge-review.sql
   psql -X -v ON_ERROR_STOP=1 -d payday_seed_review -f /tmp/judge-review.sql
   ```

   예시 ID는 실제 운영 대상이 아니다. 기본은 격리 DB에서만 전체 rollback. 성공 NOTICE JUDGE_BASELINE_RECOVERY_VERIFIED. 실패하면 중단. 실제 DB 연결/실행은 도구가 하지 않는다. 파일 및 오류 출력은 제한된 운영자만 접근한다.
4. 별도 승인 후 동일한 소스/대상/검증된 백업으로 운영 DBA가 명시적 --register --database (실제 DB명) --confirm BACKUP_AND_FENCE_VERIFIED 옵션으로 등록 SQL을 생성한다. 실제 현재 DB 및 primary, KST 일자, fence, 슬롯, 약정, 소유권, 진행 작업, baseline 부재를 재검사한다. 승인된 소스의 기존 master 행만 참조하고 공용 자료를 추가/수정하지 않는다.
5. 내부 staging은 고객 그래프를 잠근 후 삭제/재생성하지만 예외 서브트랜잭션으로 모두 rollback한다. 생성된 JSON만 기존 baseline에 등록한다. restore_one으로 실제 복원 경로도 검산하고 다시 rollback한다. 원래 그래프·사용자 인증·generation 0·journal 미생성을 확인 후 등록만 commit한다. 시퀀스 ID 소비는 rollback되지 않으므로 검토 실행도 운영에서 하지 않는다.
6. 관리자에서 해당 계정 하나만 READY 확인 후 기존 개인 초기화 절차 실행. 동일 심사위원 QR 재접속, 최초 설정·알림 선택, 월급 지급 검산 및 수신 확인. 전체 초기화 금지. 실제 초기화는 이 도구의 책임이 아니다.

## 제한

- 신규 ID는 PostgreSQL sequence가 예약한다. 직접 ID 삽입/sequence 재설정 등 일반 운영 계약을 벗어난 writer가 있으면 적용 금지.
- 기존 복구 도구가 요구하는 master 행이 하나라도 없거나 현재 원장이 모호하면 fail closed. 기존 공용 약정 생성까지 허용하지 않는다.
- 회사 표시명 및 생활비 계좌는 #246 확정 정책에 따라 승인 원천과 동일한 급여 계좌로 채우고 알림은 미선택 유지. #247과 운영 연계 검증 필요.
- SQL 생성 테스트는 DB 실행 테스트를 대체하지 않는다. 실제 격리 PostgreSQL 실행, 지급 및 알림 결과, 운영 승인 전 등록 금지. 기본 API 및 DB 스키마/권한 변경 없음. 운영 백업·대상 계정 검증은 아직 미수행.
