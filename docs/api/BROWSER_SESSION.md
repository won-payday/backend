# 브라우저 인증 계약 (#160 병합)

- 브라우저는 동일 출처 HTTPS 및 공통 X-Payday-Browser: 1 헤더 사용. 제공된 Sec-Fetch-Site는 same-origin만 허용. 교차 출처 credentialed CORS 금지.
- API-28 로그인 및 승인된 API-33 가입: 브라우저 성공 응답은 accessToken=null, tokenType=Cookie. 서버가 __Host-payday-session(Secure, HttpOnly, SameSite=Strict, Path=/, Domain 미설정)을 발급. 헤더 없는 기존 고객은 Bearer 유지. Cache-Control: no-store, JWT 1시간.
- 고객 보호 API는 쿠키 또는 기존 Bearer. 동시에 전송하지 않고 브라우저 JS에 토큰을 복제하지 않는다. 쿠키 변경 요청은 의도 헤더 필수. 기관 API-12 및 숨김 운영자 경로는 각각 전용 인증.
- GET /api/v1/auth/session: 유효 인증 시 {success:true,data:{userId},error:null}, 캐시 금지. 이름·JWT·만료 연장 없음. 401/503 구분.
- POST /api/v1/auth/logout: 의도 헤더 필수, 만료 또는 쿠키 없음에도 쿠키 삭제 및 {success:true,data:null,error:null}. 의도 불일치 403. 복사 JWT 전역 폐기 및 금융 상태 초기화 아님.
- API-39/40은 문서 ID 제안이며 경로는 이미 구현. FE #86 공통 auth/client 재사용. #162의 중복 헤더·쿠키 검증은 별도 미병합 보안 작업. 최종 실제 Springdoc/HTTPS/Android/DEV 및 가입·PWA 검증은 #68/#149/#161.
