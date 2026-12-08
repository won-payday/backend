# #196 심사위원 QR·PC 접속 코드 인증 (검토 후보)

## 구현 범위

- #194 사전 생성 6개 독립 계정의 운영 승인 배정표에서 심사위원 4명을 지정. 필요한 경우 발표자/예비도 명시 허용(4~6개 owner). 한 고객은 모바일 QR·PC 코드 각 1개, 독립 1회 교환. 기존 일반 로그인/회원가입과 금융 조회·동의/승인 정책 그대로.
- QR 256비트(43자리 base64url), PC 60비트(12자리 Crockford Base32, 4-4-4). 원문은 발급 파일로만 전달. 장부에는 행사 키 HMAC-SHA256 지문, owner·계정 식별/해시 바인딩 지문, 랜덤 세션 UUID, 종류, 만료, 사용 여부, 시도량만 저장한다. JWT에 별도 서명된 di 클레임을 넣고 보호 요청마다 현재 계정 해시와 장부·행사·허용 고객을 확인. 일반 JWT에 di 없음, 기존 인증 유지. 초대 JWT는 Bearer 인증 불가.
- 행사 승인 범위의 시작/종료(최대 24시간), 자격 TTL(행사 종료 이내), 기존 JWT 3600초 및 행사 종료 중 먼저 도달 시 세션 종료. 개별 재발급/폐기는 해당 종류로 발급한 세션만 종료. REVOKE_ALL은 해당 행사를 영구 종료(재발급 불가). 설정 OFF도 초대 세션 차단. 이미 인수한 동시 진행 요청까지 취소한다고 간주하지 않는다. 일반 logout은 쿠키 삭제, 이후 접속은 운영자 재발급. #197 실제 AI 권한/호출량은 독립 승인 필요.

## 저장 경계 · 필수 운영 승인

기존 DB 테이블/ERD/날짜별 archive에 인증 상태를 억지로 넣지 않는다. #197 후보와 같은 **단일 호스트의 영속 파일 운영 전제**로, 별도 인증 장부 디렉터리의 스냅샷과 고정 잠금 파일을 사용한다(AI 예산 장부와 분리). 이 방식은 다중 호스트/서로 다른 컨테이너 로컬 복사본에서는 안전하지 않다. DB 원장 방식이 필요한 환경이면 별도 설계 승인 전 활성화 금지.

- 인프라 담당이 승인한 로컬 POSIX 파일시스템에서 WAS의 모든 프로세스와 운영 CLI가 **동일한 영속 디렉터리와 고정 잠금 파일(<장부파일명>.lock)의 동일 inode**를 공유하도록 한다. 데이터 스냅샷의 inode는 원자 교체마다 달라진다. 데이터 파일 하나만 bind mount하지 말고 승인된 디렉터리 전체를 공유한다. 실제 배포/재기동 간 유지되는 기존 볼륨 가능 여부 확인. 절대·정규화 경로, symlink 없는 실제 0700 디렉터리/0600 파일, 운영자/실행 역할의 접근권한과 OS 파일 잠금/강제 쓰기(fsync) 및 권한 검증. Windows 기본 파일시스템 지원 아님; 승인된 Linux 실행 환경 사용.
- INIT만 신규 0600 고정 잠금 파일을 CREATE_NEW하고 행사 키 HMAC 표식 및 디렉터리를 fsync한다. 잠금 파일과 스냅샷 중 하나라도 있으면 재초기화 금지. 모든 읽기/교환/발급/폐기는 고정 파일 OS 배타 잠금을 공유하며 표식 검증 후 디렉터리 fsync와 현재 스냅샷 HMAC·상태 검증을 수행한다. JVM/OS 잠금 경합만 합산 약 1초(25ms polling) 대기. 동일 잠금 아래 새 0600 임시 파일에 전체 HMAC 스냅샷 쓰기 → 파일 force(true) → 동일 디렉터리 ATOMIC_MOVE(기존 스냅샷 교체) → 디렉터리 force(true) 완료 후에만 결과를 반환한다. 비원자적 move, 기존 스냅샷 truncate, fsync/쓰기·인증 콜백 재시도 없음. 잠금/동기화/파일 손상·소실은 503. 임시 파일은 자동 승격하지 않는다.
- 교체 전 중단은 이전의 정상 스냅샷을 보존한다. 교체 후 디렉터리 fsync 전 중단은 이전/새 완전한 스냅샷 중 어느 것이 남을지 단정할 수 없다. 해당 작업 성공 응답은 반환하지 않으며 다음 작업은 디렉터리 fsync 성공 후 현재 HMAC 상태만 사용한다. 이미 디렉터리까지 fsync되어 성공 반환한 소비/철회는 승인된 파일시스템 내구성 전제에서 되돌아가면 안 된다. 실제 전원 장애·스토리지 손상·과거 정상 HMAC 파일 복원까지 방지한다고 주장하지 않는다. 미확정 교환·발급·철회는 운영자가 확인 후 필요한 종류만 폐기/재발급하며 자동 재전송 금지. 장부 또는 고정 잠금 소실/손상·상태 불명·파일시스템 보장 실패 시 OFF 유지 및 승인된 복구 판단. 복구 불가 시 새 행사·키·장부를 명시 승인 후 준비. 임의 복원·잠금 파일 삭제/rename·임시 파일 승격 금지.
- 구형 단일 장부 버전과 신형 고정 잠금 버전을 같은 행사에 혼용하지 않는다. 구형 장부에 새 lock을 붙이거나 자동 변환하지 않는다. 첫 운영 전 새 코드 기준으로 승인된 신규 행사 INIT. 이미 발급된 구형 행사가 있다면 임의 삭제·초기화 없이 종료/폐기 및 승인 후 새 행사 준비.
- sessionActive도 매 보호 요청에 배타 잠금과 디렉터리 동기화를 수행하고, exchange는 잠금 안에서 DB 조회와 시도량/소비 두 차례 스냅샷 커밋을 수행한다. DB/I/O 자체의 지연 상한은 1초 잠금 대기와 다르다. #30 활성화 전 심사위원 4명×PC·모바일 8세션의 실제 폴링·교환/재발급 동시 부하에서 p50/p95/p99 지연, 503 및 잠금 대기 초과 건수, DB/디스크 지연을 측정한다. 지연·503 허용 기준은 팀 승인으로 확정하며 기준 미달 시 OFF 유지. 캐시로 철회를 우회하거나 잠금 시간을 무조건 늘리지 않는다.
- 실제 HTTPS 동일 출처, Gateway 직접 WAS 우회 차단, 신뢰 프록시의 실제 클라이언트 IP별/전체 요청 제한(잘못된 JSON/헤더 포함), 요청 본문 크기/타임아웃, body/쿠키/fragment 로그 금지, Referrer-Policy/no-store, 승인된 실환경 테스트가 필수. WAS 장부에는 고정 1분창 전체/직접 peer(HMAC)/일치한 자격의 고객별 시도량 저장. 모르는 자격은 고객 식별 불가이므로 전체/peer 제한. WAS가 Gateway peer만 보는 환경에서는 실제 사용자 IP별 제한이 아니며, Gateway에서 반드시 별도 제한. 고정 창 경계에서 두 창 합산 가능. 수치는 운영 승인으로 설정.
- 실제 발급 값/계정 매핑/키/장부·원문 파일·인쇄물·JWT를 레포, 공개 PPT, 외부 QR 사이트, 채팅 또는 CI artifact에 게시하지 않는다. 모든 WAS의 시간 동기화 및 설정/행사 키/장부 동일성 확인. 키를 JWT_SECRET과 분리한다. 공개 FE Mock 경로와 실제 AI의 서버 권한은 #148/#197에서 검증.
- 다중 호스트, OS 잠금/fsync 미확인, 직접 우회 또는 실제 IP 제한 미검증, 승인 계정/실모델 미확인, #70 백업·보존 절차 미준수 시 APP_DEMO_INVITE_ENABLED=false 유지. 이 PR에서 실제 볼륨/인프라/DB/비밀 설정 변경 안 함.

## API (번호 제안 API-44)

POST /api/v1/auth/demo-invite/exchange. JSON kind(QR|PC_CODE), credential만. 브라우저 의도/Origin 정확 일치, Authorization 금지, 기존 쿠키 있으면 409(유효/만료 구분 없이 명시 logout 필요). GET 미지원. 성공 기존 Cookie LoginData, accessToken=null. 401 DEMO_INVITE_INVALID는 잘못됨·미등록·사용·만료 통합, 429 DEMO_INVITE_RATE_LIMIT, 409 DEMO_INVITE_SESSION_CONFLICT, 403 헤더/출처, 400 형식, 503 OFF/장부·DB 장애. 응답 유실 시 같은 값 자동 재전송하지 않고 세션 확인 및 재발급. [FE 연동](FRONTEND_GUIDE.md) 참조.

## 운영자 명령

#194 [계정 생성](../seed/v2.1/demo-date/DEMO_ACCOUNT_BATCH.md) 후 실제 DB의 배정표와 독립 원천, 승인된 실모델 유형/계정 확인. CLI는 DB 읽기만 수행하고 원문을 보호된 로컬 신규 파일로 작성한다. 개발 서버와 동일한 승인 장부에 접근해야 하며 별도 명령 실행 경로/SSH/DB 읽기 자격 증명 전달은 루비님과 협의한다. 실제 값은 명령 인자/공유 로그에 넣지 않고 승인된 환경으로 주입한다.

| 환경변수 | 승인된 설정 |
|---|---|
| APP_DEMO_INVITE_ENABLED | 기본 false. 승인 완료 뒤 WAS만 true |
| APP_DEMO_INVITE_ACCESS_CONTROLS_APPROVED | 기본 false; 인프라/접근/운영 승인 확인 후 true |
| APP_DEMO_INVITE_PATH | 승인 0700 영속 디렉터리 안 스냅샷의 정규 절대경로 (동일 디렉터리의 .lock 및 임시 파일 사용) |
| APP_DEMO_INVITE_EVENT | 행사 UUID (새 행사마다 별도) |
| APP_DEMO_INVITE_KEY | JWT와 별도 32바이트 난수의 unpadded base64url (비공개) |
| APP_DEMO_INVITE_ORIGIN | 승인된 HTTPS origin(끝 슬래시/경로 없음) |
| APP_DEMO_INVITE_STARTS_AT / ENDS_AT | ISO Instant, 인쇄/검증 포함 최대 24시간 |
| APP_DEMO_INVITE_GLOBAL_LIMIT / PEER_LIMIT / OWNER_LIMIT | 승인된 1분창 한도(전체 1~1000, peer/owner ≤ 전체) |
| APP_DEMO_INVITE_ALLOWED_OWNERS | #194 배정표의 내부 owner ID 4~6개(쉼표, 중복 금지) |

명령: `./gradlew manageDemoInvites --no-daemon` (승인된 Linux 환경; 실제 장부 공유 검증 후). 운영자 입력은 환경으로만 전달한다.

| 명령 | PAYDAY_DEMO_INVITE_ACTION | 추가 조건 |
|---|---|---|
| 초기화 | INIT | 승인 flag true, 스냅샷 및 고정 .lock 모두 존재하지 않아야 함 |
| 발급·재발급 | ISSUE | OWNER, LOGIN_ID, KIND(QR/PC_CODE/BOTH), TTL_SECONDS, OUTPUT, DB 확인/접속 값, 대상 확인값 |
| 종류별 또는 고객 폐기 | REVOKE | OWNER, KIND(QR/PC_CODE/BOTH), 대상 확인값 |
| 행사 전체 종료 | REVOKE_ALL | 명시 행사 확인, 이후 동일 장부 발급 불가 |

모든 명령에 PAYDAY_DEMO_INVITE_CONFIRM = 절대장부경로|행사UUID|ACTION. ISSUE는 기존 #194의 PAYDAY_DEMO_DB_URL, NAME, USERNAME, PASSWORD 사용(localhost SSH 터널, PG17/DB명 대조, SELECT 권한; 실제 대상/배정 확인). 추가 PAYDAY_DEMO_INVITE_OWNER, LOGIN_ID, KIND, TTL_SECONDS, OUTPUT 및 PAYDAY_DEMO_INVITE_TARGET_CONFIRM = DB URL|owner|loginId|kind|TTL|출력절대경로. REVOKE의 대상 확인값 = owner|kind. 이 확인값은 실제 운영 승인 기록을 확인했다는 명시 선언이며 자동 승인자 인증이 아니다.

ISSUE는 실제 owner/login ID와 독립 SG 은행 원천·활성 해시를 확인한다. 예약 ID만으로 생성 provenance를 증명할 수 없으므로 #194 배정표와 생성 기록을 승인자가 확인해야 한다. 출력은 장부 디렉터리 외부, WAS 컨테이너에 마운트하지 않는 별도 0700 디렉터리의 새 0600 파일. QR 항목은 승인 origin/judge#invite=... URL, PC_CODE 항목은 4-4-4 코드. 실제 값은 출력 파일에서만 확인하고 오프라인 QR 변환 후 FE #151 HTML에 적용. 4명분 별도 발급, 배부용 자격을 실스캔하지 않음(테스트용 발급 후 폐기/재발급). ISSUE 도중 실패하면 빈/부분 출력 파일이 남을 수 있다. 원문·커밋 상태가 불명일 수 있으므로 자동 삭제/덮어쓰기/재시도 금지. 실패 상태 확인 및 필요한 종류 폐기 후 **새 OUTPUT 절대경로와 그 경로를 포함한 새 TARGET_CONFIRM**으로 명시 재발급한다. 기존 출력 파일은 비공개 보존/승인된 폐기 절차를 따른다. stdout은 고정 상태 코드만 남긴다. 종료 후 REVOKE_ALL 및 WAS OFF, #197 AI 권한 철회. 원문 파일/인쇄물 폐기 방법은 운영 승인 기준을 따름.

## 검증 상태

- 단위: 난수/정규화, 서로 독립인 두 수단, 재기동 객체에서 소비 유지, 경쟁 1회, 재발급·폐기, 만료/시도 제한/손상 차단, JWT 일반/초대 구분.
- rolling-postgres CI: #194 실제 커밋된 6개 합성 계정 중 4명에 대해 8개 교환, Cookie, 재사용/기존 세션/타 출처/Bearer 차단, 현재 고객 세션/CONNECT, 철회 후 차단, 원본 DB 불변을 검증하는 테스트와 skip 방지 추가. 실제 CI 결과는 PR에서 확인.
- 실제 다중 JVM/컨테이너 동일 inode·재기동/장애, 실제 최소 권한 운영 CLI, 인프라/IP 제한·HTTPS·FE/PWA, 실모델 및 비용 통제: NOT_RUN. 운영 활성화 금지.


### #202 통합 보완

- #201이 develop에 머지되어 운영 AI 허용 고객·예산과 초대 인증은 모두 기본 OFF인 별도 경계로 유지한다. 승인 배정표의 동일 내부 고객 ID를 두 설정에 각각 적용해야 한다. QR/PC 세션은 같은 고객으로 인증되며 새 초대/재로그인으로 #197 장부를 초기화하지 않는다. 행사 종료 시 초대 폐기와 AI 승인 철회 모두 수행한다.
- 합성 CLI 회귀는 INIT·중복 초기화 차단·승인/대상 확인값·실제 격리 PG17 읽기·발급 파일 0600·기존 출력 덮어쓰기 차단·종류별 재발급/철회·전체 종료를 검사한다. 테스트용 장부만 생성/정리하며 실제 발급·운영자 실행은 NOT_RUN. 별도 JVM 파일 잠금 경합의 해소/기한 초과도 합성 단위 검증 대상으로 추가한다. 운영 고정 잠금 inode/디렉터리 원자 교체 및 fsync/재기동·Gateway·실제 비용/권한 통합·FE 및 #161 인수는 별도이다.


### 설정 실패 및 장애 검증 후속

- enabled=false 기본값은 조용히 OFF. enabled=true인데 승인 flag가 false이면 고정 경고 DEMO_INVITE_APPROVAL_REQUIRED_DISABLED, 승인 true인데 파싱 실패 또는 JWT 키 재사용이면 DEMO_INVITE_CONFIG_INVALID_DISABLED만 기록하고 초대 인증 OFF(503)를 유지한다. 원문·경로·계정·예외 메시지·stack trace를 남기지 않고 기존 로그인/가입을 중단하지 않는다.
- 합성 검증: 교체 직전 I/O 실패에서 기존 성공 세션 및 HMAC 스냅샷 유지, 교체 뒤 동기화 실패 시 성공 로그인 반환 금지, 고정 잠금 inode 및 0600 유지, 잠금 손상/소실·구형 장부 자동 INIT 금지, 기존 별도 JVM 경합 및 실제 CLI의 실패 출력 경로 재사용 차단. 실제 운영 볼륨에서 ATOMIC_MOVE/파일 및 디렉터리 fsync/재기동·전원 장애 내구성·8세션 동시 부하 검증은 NOT_RUN.
