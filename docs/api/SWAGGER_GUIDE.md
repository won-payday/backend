# Swagger 및 OpenAPI 확인 가이드

## 이미 구성된 것
Backend develop의 build.gradle에는 springdoc-openapi-starter-webmvc-ui:3.1.1, application.yml에는 /swagger-ui.html, /v3/api-docs가 설정되어 있다. SecurityConfig는 /swagger-ui.html, /swagger-ui/**, /v3/api-docs/**를 허용한다. #15에서 고객 JWT 필터와 실행 OpenAPI의 bearerAuth를 구현한다. 실제 DEV 서버 검증은 #70에서 수행한다.

## 설계용 vs 실행용
| 대상 | 방법 |
| --- | --- |
| 설계 계약 | GitHub docs/api/openapi.yaml (OpenAPI 3.1.0, v0.3.0-review, JSON 문법 YAML 호환). 승인된 버전을 내려받아 로컬 Swagger Editor/승인된 도구에서 열기. 내부 명세·고객/인증정보를 공개 웹 서비스에 올리지 않음 |
| 실행 계약 | Backend Controller/DTO를 springdoc이 자동 생성하는 /v3/api-docs, /swagger-ui.html |
| FE | 승인 OpenAPI를 기준으로 타입 및 MSW 작성. 현재 자동 생성/CI 계약검사 미설정 |

GitHub YAML을 커밋해도 실행 Swagger에는 자동 반영되지 않는다. 현재 구조에서는 Springdoc의 실제 구현 문서를 그대로 유지하고 설계와 비교한다. 별도 Swagger 서버, 라이브러리 추가, Gateway 변경은 이번 PR에 없음.

## 로컬 확인 (Windows CMD)
Backend README에 따라 JDK 21, Docker Desktop, PostgreSQL 준비 후 backend 디렉터리에서 기존 환경 변수를 설정하고 실행한다.
```cmd
gradlew.bat bootRun --args="--spring.profiles.active=local"
```
- http://localhost:8080/actuator/health : UP 확인.
- http://localhost:8080/swagger-ui.html : UI 및 리다이렉트 확인.
- http://localhost:8080/v3/api-docs : JSON 확인. 현재 Controller가 없으면 paths가 비어 있을 수 있다.
- #15 로그인 API에서 발급받은 합성 고객 accessToken을 Swagger Authorize의 bearerAuth에 입력한다. Bearer 접두어는 Swagger UI가 붙인다. 키/비밀값을 문서/채팅에 남기지 않는다.

## DEV 연결 (인프라 담당자 확인 필요)
Backend AGENTS/조직 컨벤션에 대표 Gateway가 /api/v1를 WAS:8080으로 전달한다고 적혀 있다. 실제 DEV 주소 및 Gateway 설정 파일은 확인되지 않았으므로 아래는 요청할 경로이며 이미 배포됐다는 의미가 아니다.
| 경로 | 대상 |
| --- | --- |
| / | WEB |
| /api/v1 및 /api/v1/** | WAS |
| /swagger-ui.html | WAS (리다이렉트 보존) |
| /swagger-ui/** | WAS (JS/CSS 포함) |
| /v3/api-docs 및 /v3/api-docs/** | WAS (swagger-config 포함) |

승인된 DEV 접속 방식(VPN/SSH 터널/내부 주소 등)은 인프라 담당 확인. /actuator/prometheus, DB 포트, 관리자 포트를 공개할 필요 없음. Swagger를 인터넷에 무조건 공개하지 않는다. Gateway 접두어/HTTPS가 있다면 X-Forwarded-Proto/Host/Prefix와 Spring forwarded header 처리 설정을 함께 검토(실제 토폴로지에 맞게 신뢰 프록시만). Try it out의 서버 URL이 DEV 동일 origin /api/v1를 가리키고 localhost/내부 WAS IP 또는 중복 prefix가 아닌지 확인한다.

## DEV 점검 순서
1. 인프라 담당에게 접속 URL, 네트워크 권한, Swagger 경로 라우팅 여부 확인.
2. 승인된 환경에서 Swagger UI, /v3/api-docs, /v3/api-docs/swagger-config가 올바른 응답인지 확인(HTTP 200, JSON/정적 리소스). 302 리다이렉트는 정상일 수 있다.
3. 404/React HTML이면 Gateway가 WEB으로 보내는지, UI만 뜨면 JS/CSS와 swagger-config 경로 확인.
4. 로그인/JWT 구현 후 합성 사용자로 API 호출. 401/403은 인증 확인, 502/504는 WAS/Gateway 연결·timeout 확인. 임시 분석 시작·수정은 /runs/{runId}/start 및 /runs/{runId}/revisions의 202 + GET /runs/{runId}, API-30 적용 이후 실제 planId로 /plans의 승인·실행을 호출한다. 실행은 202 + GET /executions/{executionId} 계약 제안.
5. /v3/api-docs와 승인된 openapi.yaml을 경로/메서드/스키마/오류 기준 비교. 실제 테스트는 팀원이 승인된 DEV 환경에서 수행.

#90 작업 브랜치: POST `/api/v1/runs/{runId}/opinions`, OpinionInput 및 Run.opinions DTO를 추가했습니다. Swagger 실제 생성 및 실행 응답·200/202/오류 계약은 CI 및 DEV에서 대조합니다.
