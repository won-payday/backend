# 우리은행 홈 계좌 조회 (모의 서비스)

GET /api/v1/home/accounts — 본인 고객 JWT Bearer 또는 기존 브라우저 쿠키 인증 필요. 고객 ID 요청 파라미터 없음. Cache-Control: no-store.

페이데이 마이데이터 연결 여부와 별도로 모의 우리은행 자체 원천인 bank_account에서 본인 소유의 활성 원화 일반 입출금 계좌(0010001, DEMAND_DEPOSIT, ACTIVE, is_minus=false)만 읽는다. 외부 기관, 카드, 증권 및 기존 /assets 권한은 변경하지 않는다. 기존 DB 값만 표시하며 새 금융 데이터나 원천 조회 증빙을 생성하지 않는다.

응답 data: { accounts: [{ productName: string|null, maskedNumber: string|null, balanceKrw: integer|null, asOf: string|null }] }. 계좌 순서는 기존 소유권 조회의 내부 ID 오름차순이며 홈 대표는 첫 계좌를 사용한다. 번호는 검증된 마스킹 원천의 마지막 네 자리만, 잔액은 확인 시각과 유효한 원 단위 금액이 있는 경우만 반환한다. 빈 배열은 해당 조건 계좌 없음, null은 미확인, 0은 0원. 인증 실패는 기존 401, 서버 실패는 기존 공통 오류 처리. 실제 은행 연동이 아닌 DB 기반 모의 조회다.
