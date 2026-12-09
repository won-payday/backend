# #196 공통 QR 자동 가입 검토안

POST /api/v1/auth/judge/prepare: 동일 HTTPS Origin 및 X-Payday-Browser: 1, Authorization 없음. 복구 쿠키 발급만 수행. POST /api/v1/auth/judge/enter: 동일 조건 및 복구 쿠키로 가입/복구. 공통 LoginData Cookie 응답. 기존 /auth/session의 demoInvite=true로 확인.

- J9 + 8자리 대문자 16진 ID를 예약한다. 무작위 256비트 nonce의 HMAC에서 ID와 별도 BCrypt 비밀번호를 도출한다. 충돌 시 비밀번호 검증으로 다른 계정에 연결하지 않는다. 복구 쿠키는 행사 UUID 및 만료에 서명하며 최대 4시간, 연장하지 않는다. 기존 users 및 금융 데이터 스키마만 사용한다.
- app.judge.enabled=false 기본; access-controls-approved=true, event(UUID), starts-at/ends-at(UTC, 최대 4시간), origin(HTTPS), key(32바이트 base64url), max-accounts(1~50). 기존 가입 pack 및 admission 승인 필요. 두 WAS 동일 설정과 키 필요. 행사 중 키/기간/UUID 변경 금지. 기존 개인 초대와 행사 UUID 중복 금지.
- PostgreSQL 가입 잠금으로 한도·순번·금융 복제를 직렬화. 기존 계정 삭제/DB 복원 시 누적 한도 보존이 안 되므로 행사 중 금지. 기존 J9 예약 범위 충돌 사전 조회 필요. 일반 로그인/가입 경로 차단. 쿠키 유실 시 신규 발급, 이전 계정 식별 불가.
- 주의: 신규 동적 계정의 AI 권한 및 두 WAS 공통 AI 예산 장부는 별도 후속 작업 필요. 기존 파일 장부를 우회하지 않는다. 실제 운영 활성화 금지. FE prepare 호출 및 만료된 로그인 쿠키 처리 연동 필요.
- 코드 검토안이며 실제 DB/환경 변경 및 실기기 검증 미수행.

## 12/09 확정 방향 · 발표 슬라이드 QR 1개

개별 QR/인쇄물 배부를 채택하지 않고 /judge/ 공통 QR 하나로 예상 4명이 각자 브라우저에서 독립 DB 계정 발급·복구. 동일 브라우저 유효 쿠키 재접속은 기존 계정. P01~P05 랜덤 및 서버 승인·공유 예산 조건 유지. QR 공개만으로는 신원 확인이 되지 않으며 실제 접근 제한·정원(4명 목표와 서버 최대 발급 수 구분)·행사 운영 승인은 별도. 관리자 /users의 judgeEvent 및 judge 상세 조회 계약은 ADMIN_CONSOLE_IMPLEMENTATION.md 참고. 이번 변경에서 실제 운영 활성화/자격 발급/배포하지 않는다.
