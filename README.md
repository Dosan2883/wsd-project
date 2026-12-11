# GAMELOG — 회원 인증과 Steam 뉴스 자동 수집

헤더에서 한국어·영어와 구매 지역을 선택할 수 있습니다. 영어 이름은 IGDB를 우선 사용하고, 이름이 없으면 Steam 영어 상세 정보에서 가져옵니다. 언어·지역 설정은 탭에 저장되며, 게임 상세에서 선택 지역의 가격을 확인할 수 있습니다. [기능 확장 계획 1·2단계](https://app.notion.com/p/431bcc84e50e817b8c4bdd243a10c723) [지원 국가 및 가격 동기화 가이드](docs/prices.md)

V15.1은 게임 영문 이름을 추가하고, V16은 국가별 스토어 오퍼를 게임 상세 가격 API에 추가하며, V17은 게임별 Steam 과거 공지 커서를 저장합니다. 각 응답 계약은 [게임 즐겨찾기](docs/game-bookmarks.md), [가격 API](docs/prices.md), [기사 API](docs/articles.md)에 정리했습니다.

[Steam BBCode 원문 렌더링 계획](https://app.notion.com/p/430bcc84e50e8169a968fcd62700f675)에 따라 뉴스 상세에 서식·본문 이미지·Steam 영상·클릭 후 재생하는 YouTube 프리뷰를 추가했습니다. 기존 평문은 유지하고 `V15__article_bbcode.sql`에서 별도 원문·형식 컬럼을 추가합니다. 기존 기사는 재수집 시 누락된 BBCode만 채우며 관리자 숨김과 게임 분류를 보존합니다. 지원 태그·안전 정책은 [기사 문서](docs/articles.md#steam-bbcode-원문-표시)를 참고하세요.

[서비스 완성도 고도화 계획의 5단계](https://app.notion.com/p/430bcc84e50e81c3baf2d1e06103e8ad)에 맞춰 즐겨찾기를 뉴스에서 게임으로 전환했습니다. 게임 목록·상세에서 관심 게임을 저장하고 마이페이지에서 게임·가격·뉴스 링크를 확인하며, 뉴스 목록에 관심 게임 필터를 적용할 수 있습니다. 기존 뉴스 즐겨찾기는 Flyway `V14`에서 게임별로 이관하고 뉴스 좋아요는 유지합니다. API와 저장 구조는 [게임 즐겨찾기 가이드](docs/game-bookmarks.md)에 있습니다.

[11단계 IsThereAnyDeal 가격·할인 연동](docs/prices.md)을 추가했습니다. 게임 상세에서 기준 국가의 최저가와 할인 정보를 확인하고, 관리자는 수집 관리에서 가격을 갱신할 수 있습니다. 기본값은 비활성이며 서버 환경변수 `ITAD_ENABLED=true`와 `ITAD_API_KEY`를 설정하면 사용할 수 있습니다.

[9단계 IGDB 게임·회사 정보 연동](docs/igdb.md)을 추가했습니다. 기사 게임 배지와 게임 필터에서 게임 상세 화면으로 이동하고, 관리자는 수집 관리에서 등록된 게임의 정보를 동기화할 수 있습니다. `IGDB_ENABLED`는 기본 `false`이며, 활성화하려면 백엔드에 `IGDB_CLIENT_ID`와 `IGDB_CLIENT_SECRET`을 설정합니다. 키가 없어도 게임 상세는 저장된 기본 정보를 표시합니다. 자동화 테스트는 모의 응답을 사용하며, 실 API 응답 확인에는 별도 인증 설정이 필요합니다.

[개정 기능별 상세 구현 계획](https://app.notion.com/p/41cbcc84e50e81cc9f17d4c607067235)의 **1단계 회원 인증**, **2단계 Steam 뉴스 수집**, **3단계 공개 뉴스 조회**, **4단계 뉴스 신고와 관리자 처리**, **5단계 댓글과 댓글·사용자 신고**, **6단계 회원 관리와 오조치 복구**, **7단계 좋아요·즐겨찾기·마이페이지**를 구현했습니다. React + TypeScript, Spring Boot + Java 21, Spring Security, JPA, Flyway를 사용합니다.

인증 기능은 [개정 통합본의 3번 → 1단계](https://app.notion.com/p/41cbcc84e50e81cc9f17d4c607067235)를 기준으로 정지 사유·일시 안내와 새로고침 시 `/api/me` 재검증을 반영했습니다. 상세 응답 형식과 저장 정책은 [인증 API 문서](docs/auth-api.md)에 있습니다.

## 로컬 실행

실제 Steam 수집 모드는 `backend`에서 `.\run-steam.ps1`로 실행합니다. 기본 5종과 이미 등록된 게임을 기동 약 10초 후부터 수집하고, 이전 실행 종료 후 30분 간격으로 갱신합니다. 뉴스 화면에서 게임을 선택하면 해당 게임의 공지도 바로 수집합니다. 관리자는 **수집 관리**에서 등록된 게임을 일괄 수집하고 이력을 확인할 수 있습니다. [Steam 수집·실행 가이드](docs/steam-ingestion.md)에 API·정제·설정·검증 절차가 있습니다.

필수: JDK 21, Node.js 22.12 이상. Maven은 `backend/mvnw.cmd` 또는 `backend/mvnw`가 내려받습니다. Windows에서 Java 바로가기가 다른 JRE를 가리킨다면 `JAVA_HOME`을 실제 JDK 21 경로로 설정하세요.

PowerShell 터미널 1 (실제 Steam 뉴스 수집):

```powershell
cd backend
.\run-steam.ps1
```

오래된 Maven 산출물 때문에 기동에 문제가 있으면 `.\run-steam.ps1 -Clean`으로 `backend/target`을 정리한 뒤 실행할 수 있습니다.

실행 스크립트가 JDK 21을 선택하고, 현재 터미널에 `JWT_SECRET`이 없으면 난수 키를 생성합니다. 키 값은 출력하거나 파일에 저장하지 않습니다. Steam 수집 프로필로 실행하며 전체 서버 로그는 `.cache/backend-steam-startup.log`에 저장합니다. 다음과 같이 직접 실행할 수도 있습니다. 환경변수 설정은 **새 터미널마다** 필요합니다.

PowerShell 7에서 직접 실행:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$bytes = New-Object Byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes); $env:JWT_SECRET = [Convert]::ToBase64String($bytes)
cd backend
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=steam'
```

PowerShell 터미널 2:

```powershell
cd frontend
npm ci
npm run dev
```

[http://127.0.0.1:5173](http://127.0.0.1:5173)에 접속하면 로그인 없이 수집된 뉴스의 목록·상세를 볼 수 있습니다. 제목 검색, 게임 필터, 페이지는 주소에 저장됩니다. 로그인하면 ‘내 계정’을, 관리자라면 ‘수집 관리’를 이용할 수 있습니다. Vite가 `/api`를 8080 포트로 전달합니다.

기본 DB는 `backend/data/gamenews.mv.db` 파일에 보존되며, 시작 시 Flyway가 `users`, `games`, `sources`, `articles` 테이블을 생성합니다. 기존 V1 DB는 V2 마이그레이션으로 확장됩니다. 파일 DB 경로는 **backend 디렉터리에서 실행**할 때를 기준으로 합니다. JWT 키를 새로 생성하면 이전 토큰은 무효화되지만 계정과 글은 유지됩니다. 운영에서는 동일한 비밀키를 안전한 환경변수/비밀 저장소로 주입하세요. `.env.example`은 설명용이며 자동 로드하지 않습니다.

게임 메타데이터 예약 갱신은 기본 12시간 간격이며 `SYNC_GAME_DETAILS_INTERVAL_MS`와 `SYNC_GAME_DETAILS_INITIAL_DELAY_MS`로 조정할 수 있습니다. 두 값은 밀리초 단위이며 `.env.example`은 참고용 설정 목록입니다.

백엔드는 `auth`, `articles`, `bookmarks`, `comments`, `games`, `ingestion`, `igdb`, `pricing`, `reports`, `scheduling`, `sync`, `web` 도메인 패키지와 공용 `common` 기반을 사용합니다. 프런트엔드는 재사용 API·훅·컴포넌트를 `src/shared/`에, 인증·기사·게임·관리자·신고 화면을 `src/features/` 아래 둡니다. CSS는 `src/styles.css`에서 토큰과 도메인별 시트로 나눠 불러옵니다.

예시 글 생성 기능은 제거했습니다. V5 마이그레이션이 기존 데모 글·전용 출처와 기사 없는 데모 전용 게임을 삭제하며 실제 뉴스와 계정은 보존합니다.

같은 파일 DB를 사용하는 API 서버는 하나만 실행하세요. `Process terminated with exit code: 1` 위쪽 로그에 `The file is locked`가 있으면 기존 API 서버가 DB를 사용 중입니다. 기존 서버를 실행한 터미널에서 `Ctrl+C`로 종료한 뒤 다시 실행하세요. 종료 후에도 계정과 글은 파일 DB에 유지됩니다.

JWT 시작 오류가 JWT_SECRET 누락·Base64 형식·길이 중 무엇인지 구분해 안내합니다. 같은 터미널에서 키를 설정하거나 `run-steam.ps1`을 사용하세요. `.env.example`은 예시 파일이며 `.env` 파일을 만들어도 자동으로 로드하지 않습니다. 운영 실행에서는 계속 `JWT_SECRET`을 명시적으로 설정해야 합니다.

서버 내부 `ArticleStore`를 Steam 수집 모듈에 연결했습니다. 공식 공지를 BBCode·HTML 정제 후 자동 공개하며, 썸네일·발췌·실행 이력을 저장합니다. 글 API는 [docs/articles.md](docs/articles.md), 실제 수집은 [docs/steam-ingestion.md](docs/steam-ingestion.md)를 참고하세요.

## 관리자 계정

일반 가입에는 역할 입력이 없습니다. 최초 관리자 생성은 신뢰할 수 있는 서버 실행 환경에서만 다음 환경변수를 **둘 다** 설정한 뒤 백엔드를 시작합니다. 비밀번호는 공개 저장소나 이 문서에 기록하지 마세요.

```powershell
$env:ADMIN_EMAIL = 'your-admin@example.com'
$adminPassword = Read-Host '초기 관리자 비밀번호' -AsSecureString
$env:ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', $adminPassword).Password
.\mvnw.cmd spring-boot:run
```

생성 후 서버를 종료하고 `Remove-Item Env:ADMIN_EMAIL,Env:ADMIN_PASSWORD`로 설정을 제거한 뒤 다시 시작하세요. 이미 존재하는 ADMIN은 유지하며 비밀번호를 덮어쓰지 않습니다. 기존 USER를 같은 이메일의 ADMIN으로 승격하지 않고 시작을 거절합니다. 관리자도 같은 로그인 폼을 사용하며 로그인 후 관리자 페이지에서 서버 권한 검사를 실행할 수 있습니다.

## 인증 정책

- 이메일 앞뒤 공백 제거, 전체 소문자 변환 후 DB UNIQUE 적용. 동시 가입도 하나만 성공합니다.
- 비밀번호는 8자 이상, UTF-8 72바이트 이하. 공백만 있는 값은 거절하며 비밀번호 자체는 공백 제거·대소문자 변환을 하지 않습니다. BCrypt cost 12로 해시하고 응답에 해시를 포함하지 않습니다.
- 가입 DTO는 이메일·비밀번호만 허용합니다. `role`, `status` 등 알 수 없는 필드를 보내면 400이며 계정을 만들지 않습니다.
- JWT는 HS256만 허용하고 서명, `exp`, `iat`, `iss`, `aud`, `sub`, 선택적 `nbf`를 검증합니다. 유효기간 30분, 시계 오차 유예 0초. `JWT_SECRET`은 Base64 인코딩한 난수 32바이트 이상이어야 하며 누락·잘못된 Base64·짧은 키를 구분해 안내하고 시작하지 않습니다.
- 모든 보호 요청은 현재 DB의 role/status를 조회합니다. JWT의 role 주장을 신뢰하지 않으므로 기존 토큰도 회원 정지·관리자 권한 회수 직후 거절됩니다.
- 개정 계획의 3번 → 1단계에 맞춰 토큰·만료 시각만 탭 단위 `sessionStorage`에 저장합니다. 새로고침하면 `/api/me`로 현재 역할·상태를 재검증한 뒤 로그인 화면을 복원합니다. 검증 실패·만료·로그아웃 시 메모리와 저장소를 비우며, 진행 중 요청도 취소합니다. `localStorage`와 쿠키는 사용하지 않습니다.
- 정지 계정은 로그인과 보호 API 모두 403과 `suspension.reason`, `suspension.suspendedAt`을 반환합니다. 화면은 사유·정지 일시를 한국 시간으로 안내합니다. 기존 DB는 V3 마이그레이션으로 확장하며 알 수 없는 과거 정지 시각은 미등록으로 보존합니다.
- 로그아웃은 현재 클라이언트 토큰 제거입니다. 유출 토큰을 서버에서 즉시 폐기하는 블랙리스트, refresh token, 소셜 로그인, 이메일 인증, 비밀번호 재설정은 이 단계 범위에 없습니다.

## API

요청·응답 예시 및 오류는 [docs/auth-api.md](docs/auth-api.md)에 있습니다.

| 메서드 | 경로 | 권한 | 성공 |
| --- | --- | --- | --- |
| POST | `/api/auth/signup` | 공개 | 201 회원 정보 |
| POST | `/api/auth/login` | 공개 | 200 토큰·만료 시각·회원 정보 |
| GET | `/api/me` | 활성 회원 | 200 현재 회원 정보 |
| GET | `/api/admin/access` | 활성 관리자 | 200 권한 확인 메시지 |
| GET | `/api/health` | 공개 | 200 프로세스 상태 |
| GET | `/api/articles?page=&size=&gameId=&q=` | 공개 | 200 공개 글 목록 |
| GET | `/api/articles/{id}` | 공개 | 200 공개 글 상세 |
| POST | `/api/games/{id}/news/archive?count=20` | 활성 회원 | 200 게임별 과거 Steam 공지 수집 결과 |
| GET | `/api/games` | 공개 | 200 게임 목록 |
| GET | `/api/games/catalog?page=&size=&q=&country=` | 공개 | 200 게임·가격·즐겨찾기 상태 목록 |
| GET | `/api/games/{id}?country=KR` | 공개 | 200 게임 상세·가격·즐겨찾기 상태 |
| PUT / DELETE | `/api/games/{id}/bookmark` | 활성 회원 | 200 관심 게임 추가·해제 |
| GET | `/api/me/bookmarks?page=&size=&country=KR` | 활성 회원 | 200 저장한 게임·가격 목록 |
| GET | `/api/prices/countries` | 공개 | 200 가격 연동 상태·기본 국가·지원 국가 및 통화 |
| GET | `/api/games/{id}/prices?country=KR` | 공개 | 200 게임 가격 캐시 |
| POST | `/api/admin/ingestions` | 활성 관리자 | 200 즉시 수집 결과 |
| GET | `/api/admin/ingestions?page=&size=` | 활성 관리자 | 200 수집 이력 |
| POST | `/api/admin/prices/sync?country=KR` | 활성 관리자 | 200 전체 게임 가격 동기화 결과 |
| POST | `/api/admin/games/{id}/sync-price?country=KR` | 활성 관리자 | 200 단건 가격 동기화 결과 |

회원은 뉴스 상세에서 댓글을 작성하고 뉴스·댓글·사용자 신고를 제출할 수 있습니다. 관리자는 **신고 관리**에서 뉴스·댓글 숨김, 게임 분류 정정, 사용자 정지 또는 기각을 처리하고, **처리 이력**에서 오조치를 복구합니다. **회원 관리**에서는 이메일·상태로 회원을 찾고 직접 정지하거나 해제할 수 있습니다. API와 시연 순서는 [댓글·신고·복구 가이드](docs/reports.md)를 참고하세요.

## 검증

```powershell
cd backend
.\mvnw.cmd test
cd ../frontend
npm test
npm run build
```

API·프런트엔드 서버가 실행 중일 때 프로젝트 루트에서 `node scripts/http-smoke.mjs`를 실행하면 Vite 프록시를 통한 가입·로그인·인증·권한 거절, 가격 국가·스토어 오퍼, 과거 뉴스 API 권한과 뉴스 목록·상세·게임 필터를 검증합니다. 실행마다 로컬 DB에 임의 이메일의 테스트 계정 1개가 생성됩니다.

글 테스트는 공개/숨김 직접 접근, 미분류, 검색 특수문자, 안정된 페이지 정렬, 중복·동시 저장, 데모 제거 이관, 정지 회원 거절을 포함합니다. 화면 테스트는 로그인 직후 글 목록, 상세 열람, 검색·필터·페이지 이동, 빈 결과, 통신 오류·재시도, 인증 만료, 외부 링크 검사와 일반 텍스트 본문 표시를 확인합니다.

2단계는 실제 응답 자료 기반의 정제·썸네일·중복·숨김/분류 보존, 동시 수집 409, 실행권 만료 복구, HTTP 오류·재시도·시간 제한·응답 상한을 검증합니다. 관리자 화면은 모의 API로 검증합니다. 실제 Steam 호출 테스트는 `STEAM_LIVE_TEST=true`일 때만 실행하며 별도 파일 DB를 사용합니다. 2026-11-19 실호출은 5종·25건 저장 후 연속 수집에서 신규 0건·중복 25건으로 통과했습니다.

백엔드 테스트는 실제 Spring Security 필터·서명 JWT·JPA·Flyway·H2 DB로 HTTP 요청을 검증합니다. 가입/해시 저장, 동시·중복 이메일, 관리자 주입, 입력 오류, 자격 불일치, 미인증, 만료·변조·다른 알고리즘·잘못된 issuer/audience·필수 claim 누락, 관리자 권한 회수, 정지 전 JWT, 삭제 계정을 포함합니다. 프런트엔드는 가입 후 로그인 안내, 인증 헤더, 로그아웃·새로고침·만료, 관리자 거절·정지·통신 실패·늦은 응답을 검증합니다. UI 테스트의 API 응답은 모의 응답입니다.

## PostgreSQL 및 배포

`DB_URL=jdbc:postgresql://호스트:5432/gamenews`, `DB_USERNAME`, `DB_PASSWORD`를 설정하면 PostgreSQL을 사용합니다. 운영 DB는 별도로 생성하고 계정 권한을 부여해야 합니다. 마이그레이션은 H2 PostgreSQL 모드에서 검증했으며 실제 PostgreSQL 및 JCloud 배포는 아직 검증하지 않았습니다.

배포 시 `npm run build` 결과인 `frontend/dist`를 웹서버에서 제공하고 `/api`를 Spring Boot로 프록시하세요. 백엔드는 `./mvnw package` 후 `java -jar target/game-news-api-0.1.0.jar`로 실행합니다. 운영 인증 통신에는 HTTPS가 필요합니다. 현재 스코프에서는 개발 프록시로 연동하며 JCloud 구축은 별도 단계입니다.

JWT 구성 참고: [Spring Security 공식 문서](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
