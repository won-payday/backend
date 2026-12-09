# 2026-12-10 심사위원 입금 전 자료 운영 등록 승인 기록

- 범위: 2026-12-10 KST, 공통 심사위원 QR 신규 4명, P01~P04 각각 1회 순차 배정, 합성 금융 데이터.
- 승인자: 백엔드 담당자(채팅 요청자, PR 작업 계정 cheiwonlee).
- 승인 근거: 2026-12-10 채팅에서 "12/10 P01~P04 catalog 운영 등록 승인할게"라고 명시적으로 승인. 별도 팀원 승인이나 배포 완료를 주장하지 않는다.
- 검증 근거: 91a5843ceb961776edbd50deb68490a37c17302b의 전문 검사 [48355105191](https://github.com/won-payday/backend/actions/runs/48355105191) 및 검토 자료 [16310786661](https://github.com/won-payday/backend/actions/runs/48355105191/artifacts/16310786661). 12/09 및 12/10 JUDGE_FOUR_DISTINCT_PRE_CREDIT_VERIFIED 확인.
- 등록 방식: 같은 생성기의 순수 투영/컴파일 함수에서 재생성한 네 catalog 바이트를 실제 CI Node 생성 해시와 비교하고, Git blob 읽기 결과의 SHA-256 및 바이트 수까지 재검산했다. catalog 원문의 approved=false는 생성물의 REVIEW_ONLY 속성이므로 변경하지 않으며, manifest에만 approved=true를 기록한다. 별도의 로컬 staging CLI 실행을 주장하지 않는다. 최종 등록 SHA의 Node 재생성 바이트 대조와 Java/격리 PostgreSQL 검증이 추가로 필요하다.

| 시나리오 | SHA-256 | 바이트 |
|---|---|---:|
| P01 | `951b99f4775b63fad2853fa0d178339d34fdb3ec2cc6d0b4babc41ef25300791` | 371790 |
| P02 | `cb3a30bb7217ec1e80319a5327e50a0801e711368d40308f55627366b00abf91` | 373402 |
| P03 | `c00a7b54b424d7086b10902ae8909bad56e5155bef31c957f8d5dfe67eb3ba25` | 373400 |
| P04 | `2ba370bc1ecf1a533b97dfa51b346137b2d3ad988398b9f6d0987a1dfc221e13` | 373402 |

운영 등록은 PR #227 브랜치에 한정한다. 최종 CI/팀 리뷰, 실제 행사·관리자 승인 설정, 기존 발표 행사 범위의 J9 0명, 양 WAS 동일 이미지, 정원 4 및 PRD 리허설 전에는 발표 QR을 공개하지 않는다. DB 초기화·기존 계정 삭제·API 키 변경·직접 머지·배포 승인이나 실행은 포함하지 않는다. 행사 종료 후 권한을 종료하고 승인 pack을 제거하거나 다음 날짜의 검증·승인 pack으로 교체한다.
