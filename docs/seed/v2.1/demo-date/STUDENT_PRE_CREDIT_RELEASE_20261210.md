# 12/10 학생 P01 내장 입금 전 자료 등록 후보 (#206)

## 목적 및 경계

#227에서 실제 Node 생성 및 12/09·10 격리 PostgreSQL 검증을 통과한 P01 원문을 학생 전용 경로 `mock/signup/student-precredit/P01.json`에 동일 Git blob으로 등록한다. SHA-256 `951b99f4775b63fad2853fa0d178339d34fdb3ec2cc6d0b4babc41ef25300791` (371790 bytes). P01 급여 전 250,000원, 급여 3,200,000원, 지급 후 3,450,000원. 학생 고정 P01 복제·학생별 독립 소유권·관리자 지급·유료 AI 차단은 기존 서비스를 사용한다. 원천의 금융 수치/스키마/API/인프라 변경 없음.

심사위원 pack의 승인(12/10, P01~P04 심사위원 전용)은 학생 승인으로 자동 상속하지 않는다. 학생 전용 manifest는 format=1, date, persona=P01, sha256, approved로 구성하며 처음에는 approved=false. 별도 학생 자료 운영 등록 승인 후 같은 PR에서 approved=true로 변경하고 승인 기록 및 최종 CI를 확인한다. catalog 자체의 approved=false는 검토 원문 속성이므로 변경 금지. 학생·심사위원의 행사/자료 교체 및 제거를 독립 관리한다.

## 운영 선택 규칙 (기존 가입 명세의 학생 외부 파일 설명 보완)

- `APP_SIGNUP_STUDENT_PRE_CREDIT_ENABLED=false` 기본 OFF 유지. 기존 학생 가입 및 접근·정원·동시성 제한, 학생 관리자 승인, 학생 고정 AI 스위치는 모두 별개이며 이 PR에서 켜지 않는다.
- pre-credit ON일 때 `APP_SIGNUP_STUDENT_PRE_CREDIT_FILE`, `APP_SIGNUP_STUDENT_PRE_CREDIT_DIGEST`, `APP_SIGNUP_STUDENT_PRE_CREDIT_DATE`가 **모두 빈 문자열/미설정**이면 학생 내장 manifest와 P01.json을 사용. 승인되지 않았거나 파일·날짜·해시·SQL guard 오류가 있으면 503. 다른 자료로 fallback하지 않는다.
- 세 외부 설정 중 하나라도 명시되어 있으면 기존 외부 파일 계약 우선. 세 값 모두 유효해야 하며 일부 설정·공백·손상·없는 경로 등은 503. 내장 자료로 자동 우회하지 않는다. 기존 승인 외부 파일 설치는 계속 지원.
- 기존 prod 설정 #231 및 자동 가입 #232에서 사용하는 공통 SignupCatalog.requireStudentSelection을 재사용한다. #231/#232의 파일·워크플로·API 문서를 변경하지 않는다. 합친 main의 최신 CI 및 실제 PRD 통합을 별도 확인.
- 승인 내장 자료는 2026-12-10 KST 06:00 이후 당일만 사용한다. 다음 날 503. 행사 종료 시 기존 학생 가입/관리자/AI 운영 플래그를 승인된 방법으로 종료하고 학생 pack 제거 또는 새 날짜 검증·승인 자료로 교체한다. 기존 고객 계정/원장 삭제 금지.
- 실제 두 WAS 활성 프로필·명시 외부 env 존재 여부, 동일 이미지 및 운영 플래그 확인 후에만 QR 공개. 별도 파일 마운트 및 신규 env 이름 없음. 기존 환경 설정 변경 권한이 없거나 명시 외부 경로가 남아 있으면 운영 활성화 보류.

## 검증

[심사위원 pack 등록/승인 기록](JUDGE_PRE_CREDIT_RELEASE_20261210.md), [#227 실제 전문 검사](https://github.com/won-payday/backend/actions/runs/48361440606). 기존 P01 원문의 검산 자료를 새로 계산하지 않는다. 새 단위 테스트는 실제 패키지 바이트 해시·승인 경계·날짜·손상·외부 우선순위 및 기존 외부 로더를 검증한다. 기존 rolling-postgres의 학생 가입/지급과 별도 자동 가입 PR의 통합 회귀도 확인해야 한다. 실제 PRD 환경, 학생 80명 동시 접속, 운영 승인·배포는 별도.
