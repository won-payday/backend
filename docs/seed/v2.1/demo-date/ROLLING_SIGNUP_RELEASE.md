# #149 상시 가입 pack 등록 — 승인 대기

## 검토 후보 증거 (2026-12-08 KST)

- #168 머지: `986551cb7e5176db573c6ed054daf3922adf0b17`.
- 등록 준비 기준 develop: `9040add44df65e99abb7839f9862de703723cb11`. #168 head와 비교하여 변경된 파일은 개발 산출물/API 문서 5개뿐이며 hash-pinned 금융 원천·기대값·달력·생성기·운영 코드와 검증기가 동일하다.
- [성공한 Rolling signup synthetic review](https://github.com/won-payday/backend/actions/runs/47891944600), attempt 1, PR head `cfc5be6d0eca768356b40b63dd141d093ce172d6`, 실제 checkout `88461e273c6b8d0bde33041956daba073895c436`.
- Artifact `rolling-signup-review-47891944600-1` (ID 16090369537), ZIP SHA-256 `29220ffd23df7743d4b82de7f55c615ec93998862b8fffc8b0659a43d1ea9af4`, 검토 manifest SHA-256 `2aa5a2ca9d332c8e202261c055b333d4dc285bd9dbcce76ac14b83701d4ca1d6`.
- ZIP 실제 다운로드 후 358개 gzip 파일의 SHA-256·일자·P01~P05 계획·미승인 상태와 증거 JSON의 해시/20개 날짜·유형 조합을 별도 검사: PASS. CI 정적 1,790건, 격리 PostgreSQL 20건 및 P01 모의 실행 PASS. 이는 금융 원천의 **팀 승인**이나 실제 외부 LLM/DEV/FE 운영 성공의 증거가 아니다.

## 승인 및 등록

- [ ] #149에서 P01~P05 모의 원천/독립 기대값 및 위 검토 manifest SHA-256에 대한 팀의 명시적 승인 기록 확인. 이 문서의 작성 시점에는 미확인.
- [ ] 승인 여부와 별개로 artifact를 압축 해제하여 `rolling-pack/` 및 `rolling-review-evidence.json`이 있는 디렉터리를 준비한다. [Artifact](https://github.com/won-payday/backend/actions/runs/47891944600)는 14일 검토용이다.
- [ ] 작업 브랜치에서 `node scripts/stage_rolling_signup_release.mjs EXTRACTED_DIRECTORY --check` 실행. 검토 증거·모든 gzip·현재 원천 재생성 결과가 일치해야 한다. 현재 원천이 달라졌으면 승인 후보 및 검증을 새로 준비한다.
- [ ] **팀 승인 기록을 확인한 경우에만** 아래 명령에서 승인된 검토 manifest digest와 실제 승인 기록 주소를 입력하여 358개 gzip과 manifest를 `src/main/resources/mock/signup/rolling/`에 일괄 등록한다. 기존 위치가 있으면 중단하며 증거 JSON은 리소스에 복사하지 않는다. 개별 gzip의 approved=false를 그대로 유지하고 manifest만 true로 설정한다. 입력하는 해시/주소는 담당자가 실제 팀 승인 여부를 검증했다는 선언이며 도구가 승인자를 인증하는 것은 아니다.

```sh
node scripts/stage_rolling_signup_release.mjs EXTRACTED_DIRECTORY --stage APPROVED_REVIEW_MANIFEST_SHA256 APPROVAL_ISSUE_URL
git add src/main/resources/mock/signup/rolling/
git diff --cached --stat
```

- [ ] 이 PR에 해당 리소스를 커밋하고 CI의 재생성 원천/압축·해시 일치 및 금융 회귀 통과, 팀 리뷰 후 작성자가 머지. **현재 PR은 등록 준비만 수행하며 실제 승인된 리소스가 없으므로 머지 금지.**
- [ ] #70 운영 승인·기존 DB/공통 마스터 보존, #149 접근·정원·비용 게이트, #161 실환경 FE/BE/AI 검증을 완료한 뒤 기존 환경변수로 활성화. 활성화 및 DEV 데이터 쓰기/초기화/배포는 이 PR에서 수행하지 않는다.
