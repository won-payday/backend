---
id: payday-backend-delivery
paths:
  - "**/Dockerfile*"
  - "**/Jenkinsfile*"
  - "**/*compose*.yml"
  - "**/*compose*.yaml"
  - ".github/workflows/**"
  - "**/build.gradle*"
  - "**/settings.gradle*"
  - "**/package.json"
  - "**/package-lock.json"
  - "**/yarn.lock"
  - "**/pnpm-lock.yaml"
---

# 빌드 및 배포
- 버전·lockfile·이미지 고정과 빌드 재현성, 최소 권한, 비밀값 런타임 주입을 검토한다.
- CI 실패를 숨기거나 신뢰되지 않은 PR에 배포 권한을 주지 않는다.
- 로컬/DEV/PRD 구분, 헬스체크 및 실패 복구, 기존 배포 계약과의 호환성을 확인한다.
- 실제 배포 성공은 증빙 없이 주장하지 않는다.
