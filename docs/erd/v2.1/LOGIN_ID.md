# ID 로그인 적용 가이드 (2026-12-01)

## 결정
우리WON뱅킹을 모의 구현하는 서비스의 로그인은 이메일이 아닌 ID와 비밀번호를 사용한다. 담당자가 최신 구현 방향으로 확정했습니다. 기존 기능 명세 F01의 1~10자 규칙은 이전 자료에서 가져온 현재 시연 설계 제약이며 실제 우리은행 로그인 규칙으로 단정하지 않습니다. 실제 우리은행 인증 서버와 연동하지 않는다.

| 필드 | 설명 |
|---|---|
| users.id | 서버 내부 고객 번호. 기존 계좌·거래·분석의 연결 및 인증 주체. 변경 금지. |
| users.login_id | 사용자가 입력하는 고유 로그인 ID. 최신 목표 대문자 영문·숫자 1~10자(소문자 불허). 필수·중복 금지. 현재 물리 CHECK 기존 호환; 전환 시 기존 ID 충돌 검증 필요. |
| users.email | 기존 합성 이메일 보존용 선택 정보. 로그인 조회에 사용하지 않음. |
| users.password_hash | 비밀번호 해시. 평문 비밀번호 또는 인증 키를 DB/로그/PR에 기록하지 않는다. |

## 실제 구현 시 순서
1. 기존 DB 백업, 개인 검증 DB에서 users.login_id를 먼저 nullable로 추가. 기존 합성 고객마다 고유한 시연 ID를 명시적으로 채운다. 기존 이메일을 자동 잘라서 ID로 바꾸지 않는다.
2. 누락/중복/형식 확인 후 UNIQUE 및 CHECK, NOT NULL 제약 추가. email NOT NULL 완화. 이미 존재하는 id/FK 및 데이터 보존.
3. PaydayUser와 Repository에서 loginId를 읽고 findByLoginId로 조회. password encoder로 password_hash 비교. POST /api/v1/auth/login 요청은 loginId/password, 성공 후 내부 id에 연결한 인증 토큰을 반환. 로그인 실패는 동일한 일반 오류로 표시(계정 존재 여부 미노출).
4. 인증 토큰 검증, 모든 고객 리소스 소유권 확인, 실제 화면 연동. 기존 합성 seed/테스트 수정 및 잘못된 비밀번호·없는 ID·이메일 형식 거절·중복 ID·인증 실패 테스트.
5. 팀 리뷰 및 실제 DB 변경 SQL 승인 후 적용. 기존 공유 DB를 초기화하지 않는다.

이 문서와 schema.sql은 설계 계약이다. 통합 PR #65의 실제 Entity, Repository, 인증 Controller/필터, Seed, DB 및 테스트는 아직 변경하지 않았다. 참고 DDL은 빈 개인 검토 DB용이며 기존 DB에 실행하지 않는다.

## 12/04 전환 기준

목표 PAYDAY, PAYDAY02~PAYDAY05. 내부 users.id/FK·금융 데이터·비밀번호 해시 보존. 서버 자동 대문자 변환 금지. DTO/Entity CHECK/SQL/Seed/활성화 스크립트·테스트와 승인된 DB 전환은 후속. 이번은 목표 의미만 갱신.
