# PRD 학생 QR HTTPS 프록시 점검 (#244)

## 증상 및 변경

12/10 학생 prepare가 COMMON_403으로 실패했다. 공개 HTTPS 및 WAS 내부 http/https 전달 헤더 테스트에서 같은 결과를 확인했다. Gateway에는 ALB가 준 X-Forwarded-Proto 전달 설정이 있지만 이전 WAS의 Tomcat 전달 헤더 설정은 미설정이었다. 이는 원인 가설이며 실제 양 WAS에서 검증해야 한다.

prod에서만 Spring Boot 4.1의 native 전달 헤더 처리와 제한된 Tomcat internal-proxies 정규식을 사용한다. 학생/심사위원의 HTTPS, Origin, 브라우저 intent, Cookie/Authorization 및 기존 계정 검사 로직을 변경하지 않는다. DB·AI·정원·초기화 설정도 변경하지 않는다.

## 운영 적용 조건 (인프라 담당자와 확인)

1. ALB HTTPS 종료 및 원본 X-Forwarded-Proto 생성, HTTP 리스너의 HTTPS 리다이렉트 확인. 양 Gateway가 ALB에서만 요청을 받으며 외부 헤더 위조가 전달되지 않는지 확인한다.
2. WAS 8080에 직접 공개 접근이 불가능하고 Gateway만 접근할 수 있도록 실제 SG 및 컨테이너 포트/네트워크를 확인한다. 다른 내부 서비스가 직접 접근하거나 Gateway와 동일한 peer로 NAT되는 경우 신뢰 범위를 재검토한다.
3. 양 WAS에서 실제 TCP 연결의 직전 peer 주소를 확인한다(Docker NAT 여부 포함). 합성 예시: `APP_TRUSTED_GATEWAY_IP_REGEX=192[.]0[.]2[.]10|192[.]0[.]2[.]11`. 실제 주소는 기존 승인된 WAS 런타임 설정에만 기록하고 저장소에는 기록하지 않는다. 두 WEB이 각각 사용하는 실제 peer의 정확한 IP만 지정한다. 모든 사설망, wildcard, 빈 신뢰 설정이나 loopback을 운영 허용값으로 넣지 않는다. 기본 미설정/빈 환경값은 실제 peer와 매칭되지 않는다.
4. 기존 직접 설정 `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`, `SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES`, `SERVER_FORWARD_HEADERS_STRATEGY` 등의 상충 여부를 확인한다. 표준 속성을 별도 덮어쓰면 위 제한을 우회할 수 있다. X-Forwarded-For에 의존한 접근/정원 정책의 영향 및 위조 요청 거부도 점검한다.
5. CI·리뷰·운영 승인 후 두 WAS에 동일 이미지·설정을 적용하고 health/기존 서비스 확인. #238이 포함된 이미지이므로 registry 사용 후 구버전 롤백 금지. 프록시 장애 시 이 변경만 되돌리는 forward fix 또는 신뢰 peer 설정 제거(학생 QR은 다시 차단됨)를 검토한다.

## 확인

- 공개 HTTPS에서 student prepare 200, 쿠키 원문 기록 금지. prepare는 계정을 생성하지 않는다.
- HTTP 및 외부 위조 전달 헤더가 접근 권한을 부여하지 않아야 한다. 비신뢰 peer 직접 호출은 SG에서 차단되거나 403.
- 승인된 합성 학생 계정 한 건에 한해 prepare → enter → session 복원, P01 및 초기 가입 상태 검증. 기존 심사위원 정원을 소모하는 신규 가입은 별도 승인 없이 수행하지 않는다.
- 양 WAS 각각 및 Gateway 경유 확인, 기존 로그인/관리자/금융 API 정상. 403이 계속되면 다른 조건(Origin, HTTPS 전달 실제 값, Cookie/Authorization) 및 실제 이미지 버전을 확인한다. 503은 기능/자료/DB 준비를 별도 확인한다.

## 참고

Spring Boot 4.1 내장 서버/프록시 설정 공식 문서 및 AWS ALB 전달 헤더 공식 문서. 실제 운영 SG, peer 주소, 배포 및 테스트 결과는 별도 확인 사항이다.
