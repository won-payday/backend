# 기존 P0 Seed 보존 및 최신 설계 적재

원본: [#60 기존 커밋](https://github.com/won-payday/backend/tree/6a460654e3d18fae5282e35cb4342a4247e50ebc/docs/seed/v2.1), 기존 P01~P05 및 독립 검산 58건. 원본 JSON/SQL/기대값은 이 PR에서 수정하지 않는다.

| 변경 | 적재/구현 |
|---|---|
| payday_setting.target_stable_ratio, target_risk_ratio, target_asset_score, score_policy_version 제거 | 기존 값은 과거 fixture/승인된 백업에서 보존, 현재 테이블 INSERT 투영에서 제외. 목표 점수로 변환 금지. |
| bank_account.is_living_account 제거 | 기존 값과 고객 선택을 확인하여 단일 living_account_id로 매핑; 근거 없으면 NULL. 급여 계좌를 임의로 생활비 계좌로 간주하지 않음. |
| payday_setting.living_account_id 추가 | 적재 초기 NULL 허용. 설정 완료/분석 시작 시 고객 소유 계좌 확인. |
| 새 임시 세션/승인/실행/버전 테이블/필드 | 기존 Seed에는 분석/배분/승인/실행 행 없음. analysis_session 빈 상태로 시작. 임의 과거 승인·실행 기록 생성 금지. |
| 계약금리/수수료율/우대금리/과세율/위험등급 | 기존 원천 및 비율 단위를 검증; 범위 위반 데이터는 보고 및 차단. 값 자동 보정 금지. |

#60에서 원본은 보존하고 최신 DDL용 적재 파일을 명시적인 투영으로 재생성한다. 참조키 이외 금융 금액·금리·계약·거래·행 수 및 58 기대값은 변경하지 않는다. 기존 16행의 상품/약정 FK 매핑 유지. P01/P04 확보금은 확인된 원천과 실제 계좌·의무를 연결하기 전 임의 값으로 채우지 않는다.

#65의 기존 DB를 적용할 때에는 백업 및 영향 분석, 실제 기존 실행/승인/재원 자료 확인 후 별도 변경 SQL 작성. 이전 분석/후보와 실행 근거가 연결되어 있다면 필요한 승인·실행 사실을 검증 가능한 원천에서 먼저 보존. 단순 DROP 또는 실제 DB 초기화 금지. 이 PR은 빈 개인 검토 DB의 참고 DDL이며 실제 데이터 이관/Seed 실행은 미수행이다.
