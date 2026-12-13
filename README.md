# GAMELOG — 게임 뉴스·정보·가격 통합 웹서비스

> **한 문장 소개**: 게이머가 Steam 공식 공지 뉴스, 게임·회사 메타데이터(IGDB), 국가·스토어별 가격(IsThereAnyDeal)을 한곳에서 조회하고 댓글·좋아요·관심 게임·신고로 참여하며, 관리자가 신고 처리·회원 관리·오조치 복구·수집 관리를 운영하는 웹서비스입니다.

---

## 1. 서비스 소개와 구현 범위

### 문제 정의
- **사용자**: 관심 있는 게임의 최신 공식 공지(패치노트·이벤트), 개발사/배급사 정보, 구매 지역별 스토어 가격을 한곳에서 확인하고 소통하려는 게이머 및 이를 운영하는 관리자
- **목적**: 여러 플랫폼에 흩어진 게임 뉴스·메타데이터·가격 정보를 자동 수집해 제공하고, 단순 조회를 넘어 신고·검토·숨김·분류 정정·정지·복구까지 이어지는 운영 업무 흐름을 서버 규칙과 트랜잭션으로 보장

### 핵심 사용 흐름
- **비회원 / 일반 회원**
  - 공개 뉴스 목록 조회(제목 검색, 게임 필터, 페이지네이션) 및 상세 열람(Steam BBCode 서식·이미지·영상·YouTube 프리뷰)
  - 회원가입·로그인 → 댓글 작성/수정/삭제, 뉴스 좋아요, 관심 게임 즐겨찾기, 마이페이지 조회, 관심 게임 뉴스 필터, 과거 Steam 공지 추가 로드
  - 뉴스·댓글·사용자 신고 접수 및 `내 신고`에서 처리 결과·사유 확인
  - 헤더에서 UI 언어(한국어/영어) 및 구매 지역(국가별 스토어 가격·통화) 전환
- **관리자**
  - `신고 관리`에서 접수된 신고를 최신순/다수 신고순으로 검토하고 뉴스 숨김·게임 분류 정정·댓글 숨김·사용자 정지·기각 처리
  - `처리 이력`에서 숨김·정지 오조치 복구(원래 조치와 연결해 새 감사 이력 기록)
  - `회원 관리`에서 회원 검색 및 직접 정지/해제
  - `수집 관리`에서 Steam 뉴스·IGDB 메타데이터·IsThereAnyDeal 가격 수동 동기화 및 수집 이력 확인

### 구현한 범위와 제한사항
- **구현 완료**
  - 회원 인증(BCrypt 해시, HS256 JWT, 매 요청 DB 권한·상태 재조회, 정지 사유·일시 안내)
  - Steam 공식 공지 자동/온디맨드/과거 아카이브 수집 및 BBCode 원문 정규화·안전 렌더링
  - IGDB 게임·회사 메타데이터 연동 및 IsThereAnyDeal 국가·스토어별 가격 비교(환경변수 활성화 시)
  - 게임 즐겨찾기·마이페이지·관심 게임 뉴스 필터, 뉴스 좋아요, 댓글 CRUD, 3종 신고(뉴스/댓글/사용자) 및 관리자 처리·오조치 복구
  - 한국어/영어 다국어 UI 및 구매 지역 선택
- **구현하지 않은 범위 및 제한사항**
  - 로그아웃은 클라이언트 토큰 제거 방식이며, 서버 토큰 블랙리스트·Refresh Token·이메일 인증·비밀번호 재설정·소셜 로그인은 범위에서 제외
  - RSS 수집 테이블(`sources`)은 준비되어 있으나 매체 재게시 허가 미확보로 기본 비활성화(`active=false`)
  - 뉴스 자동 번역 API는 포함하지 않음(원문 BBCode 렌더링 및 향후 확장을 위한 AST 인터페이스만 제공)
  - 마이그레이션은 H2 PostgreSQL 호환 모드에서 검증했으며, 실제 PostgreSQL 및 JCloud 운영 환경은 배포 시 별도 검증 필요

---

## 2. 서비스 구성과 사용 기술

### 전체 구조
```text
사용자 화면 (React SPA · TypeScript · Vite)
        │  HTTP JSON (/api) · Authorization: Bearer <JWT>
        ▼
서버 / API (Spring Boot · Spring Security · JPA)
        │  인증 → 권한 → 상태·버전·업무 규칙 검사 → 트랜잭션 처리
        ├──▶ 데이터베이스 (PostgreSQL / 기본 H2 파일 DB · Flyway V1~V17)
        └──▶ 외부 API (Steam Web API · IGDB API · IsThereAnyDeal API)
```

### 사용 기술 및 실행 조건
| 구분 | 기술 및 버전 |
| --- | --- |
| **런타임 요구사항** | **JDK 21**, **Node.js 22.12 이상** (Maven은 `backend/mvnw` 래퍼가 자동 준비) |
| **프런트엔드** | React 19, TypeScript 5.9, Vite 7, Vitest 4, React Testing Library |
| **백엔드** | Java 21, Spring Boot 3.5.16, Spring Web, Spring Validation, Spring Data JPA, Spring Security (OAuth2 Resource Server JWT), jsoup |
| **데이터베이스** | PostgreSQL (운영 권장) / H2 파일 DB PostgreSQL 호환 모드 (로컬 기본), Flyway 마이그레이션 (`V1`~`V17`, `V8` Java 마이그레이션 및 `V15_1` 포함) |

### 프로젝트 디렉터리
```text
.
├── backend/           # Spring Boot API + Dockerfile (auth, articles, bookmarks, comments, games, ingestion, igdb, pricing, reactions, reports, scheduling, sync, web, common)
├── frontend/          # React SPA + Dockerfile + nginx.conf (src/features/*, src/shared/*, src/styles/*)
├── docs/              # API·기능별 상세 문서 및 보고서(docs/report.pdf)
├── scripts/           # 실행 중 서버 대상 HTTP 스모크 검증 스크립트 (http-smoke.mjs)
├── docker-compose.yml # PostgreSQL + 백엔드 + Nginx(80포트) 통합 실행 구성
└── .env.example       # 환경변수 참고 목록 (Docker Compose는 .env 자동 로드, 로컬 mvnw는 미로드)
```

### 필수 기능 충족 요약
- **화면·서버·DB 연결**: 주요 데이터(회원, 뉴스, 게임, 댓글, 좋아요, 즐겨찾기, 신고, 조치 이력)를 RDB에 영구 저장하며 새로고침 후에도 유지됩니다. 감사 추적과 신고 근거 보존이 필요한 기사·댓글·회원은 물리 삭제 대신 **숨김(`HIDDEN`) / 삭제 표기(`DELETED`) / 정지(`SUSPENDED`)** 상태로 전환합니다.
- **회원가입·로그인**: 비밀번호는 BCrypt(cost 12)로 해시 저장하고, 보호 API는 서버에서 서명된 JWT와 DB 최신 상태를 검증합니다.
- **접근 권한**: UI 버튼 숨김과 무관하게 모든 API에서 역할(`USER`/`ADMIN`) 및 데이터 소유권(본인 댓글·본인 신고·본인 즐겨찾기)을 서버가 강제 검사합니다.
- **예외 처리·일관성**: 입력 검증(알 수 없는 JSON 필드 차단 포함), DB `UNIQUE` 제약 기반 중복 방지, `@Version` 낙관적 락·비관적 행 잠금, 다중 테이블 변경의 단일 트랜잭션 처리를 적용했습니다.

---

## 3. 업무 규칙, 상태 설계 및 주요 API

### 핵심 상태전이
| 대상 | 상태 흐름 | 규칙상 물리 삭제하지 않는 이유 및 제약 |
| --- | --- | --- |
| **기사 (`articles`)** | `PUBLISHED` ↔ `HIDDEN` | 자동 수집 시 `PUBLISHED`로 공개. 관리자 숨김 후에도 재수집 시 숨김 상태·게임 분류를 보존하며 오조치 시 `PUBLISHED`로 복구 가능 |
| **신고 (`reports`)** | `OPEN` → `RESOLVED` / `DISMISSED` | 접수 시 대상 스냅샷(`target_snapshot`) 저장. 종결된 신고는 재처리 불가(409). 숨김·정정 처리 시 같은 기사의 `OPEN` 신고를 함께 종결 |
| **댓글 (`comments`)** | `ACTIVE` → `DELETED` (작성자) / `ACTIVE` ↔ `HIDDEN` (관리자) | 삭제·숨김 시 공개 화면에는 본문과 작성자 ID를 노출하지 않되, 이미 접수된 사용자 신고의 증거와 이력을 보존. `DELETED` 댓글은 관리자가 복구 불가(409) |
| **회원 (`users`)** | `ACTIVE` ↔ `SUSPENDED` | 정지 시 사유(`suspension_reason`)와 시각(`suspended_at`) 기록. 본인 관리자 및 마지막 활성 관리자는 정지 불가 |

### 주요 행동별 실행 주체와 서버 검사 조건
| 행동 | 실행 주체 | 서버 허용 조건 (위반 시 거절) |
| --- | --- | --- |
| 회원가입 | 비회원/공개 | 정규화 이메일(공백 제거·소문자) 중복 없음(409), 비밀번호 8자 이상·UTF-8 72바이트 이하(400), `email`·`password` 외 필드 금지(400) |
| 댓글 수정·삭제 | 작성자 본인 | 활성 회원이며 본인 댓글이고 `ACTIVE` 상태, 선택 버전 일치(타인 403, 충돌 409) |
| 신고 접수 | 활성 회원 | `(reporter_id, target_type, target_id)` 중복 불가(409). `USER` 신고는 해당 사용자가 작성한 공개 댓글을 근거(`evidenceCommentId`)로 포함 |
| 신고 처리(숨김·정정·정지·기각) | 활성 관리자 | 대상 행 잠금 후 `reportVersion`·`targetVersion` 일치 및 `OPEN` 상태 확인(409). 대상 변경 + 신고 종결 + `moderation_actions` 기록을 단일 트랜잭션 처리 |
| 오조치 복구 / 직접 회원 정지 | 활성 관리자 | 대상 버전 일치 확인(409). 본인 관리자·마지막 활성 관리자 정지 거절. 복구 시 `previousActionId`로 원래 조치 연결 |
| 일괄 뉴스 수집 | 활성 관리자 / 스케줄러 | 출처별 DB 실행권(`ingestion_lease`) 획득 시 실행, 동시 실행 시 409 |

### 인증·보안 정책
- JWT는 **HS256**만 허용하며 서명, `exp`, `iat`, `iss`, `aud`, `sub`를 시계 오차 유예 0초로 검증합니다(유효기간 30분).
- 모든 보호 요청은 JWT 내부 권한을 신뢰하지 않고 **DB의 현재 `role`·`status`를 매번 조회**합니다. 정지된 계정은 기존 유효 토큰으로도 즉시 `403 ACCOUNT_SUSPENDED`와 정지 사유·일시를 반환합니다.
- 브라우저는 `localStorage`와 쿠키를 사용하지 않으며, 탭 단위 `sessionStorage`에 `accessToken`과 `expiresAt`만 저장합니다. 새로고침 시 `GET /api/me`로 재검증해 화면을 복원합니다.

### 주요 API 요약
상세 요청·응답 스키마와 오류 코드는 `docs/` 하위 문서를 참고하세요.

| 영역 | 메서드 및 경로 | 권한 | 설명 |
| --- | --- | --- | --- |
| **인증·상태** | `POST /api/auth/signup`, `POST /api/auth/login` | 공개 | 회원가입(201), 로그인 및 JWT 발급(200) |
| | `GET /api/me` | 활성 회원 | 현재 DB 기준 회원 정보 조회 |
| | `GET /api/admin/access`, `GET /api/health` | 관리자 / 공개 | 관리자 권한 확인, 서버 헬스 체크 |
| **뉴스** | `GET /api/articles?page=&size=&gameId=&steamAppId=&q=&onlyBookmarkedGames=` | 공개 (관심 게임 필터는 회원) | 공개 뉴스 목록·검색·게임 필터·온디맨드 수집 |
| | `GET /api/articles/{id}` | 공개 | 뉴스 상세(평문 + Steam BBCode 원문) |
| | `POST /api/games/{id}/news/archive?count=20` | 활성 회원 | 게임별 과거 Steam 공지 추가 수집 |
| **게임·가격·즐겨찾기** | `GET /api/games`, `GET /api/games/steam`, `GET /api/games/catalog`, `GET /api/games/{id}` | 공개 | 게임 목록, Steam 검색, 카탈로그·가격, 게임 상세 |
| | `GET /api/prices/countries`, `GET /api/games/{id}/prices?country=KR` | 공개 | 지원 국가·통화, 국가·스토어별 가격 조회 |
| | `PUT` / `DELETE /api/games/{id}/bookmark`, `GET /api/me/bookmarks` | 활성 회원 | 관심 게임 등록·해제, 마이페이지 목록 |
| **댓글·반응·신고** | `GET /api/articles/{id}/comments`, `POST /api/articles/{id}/comments`, `PATCH`/`DELETE /api/comments/{id}` | 공개 / 회원 / 작성자 | 댓글 조회·작성·수정·삭제 |
| | `GET /api/articles/{id}/reactions`, `PUT`/`DELETE /api/articles/{id}/like` | 공개 / 회원 | 뉴스 좋아요 조회·추가·취소 |
| | `POST /api/reports`, `GET /api/me/reports` | 활성 회원 | 뉴스·댓글·사용자 신고 접수 및 내 신고 조회 |
| **관리자 운영** | `GET /api/admin/reports`, `GET /api/admin/reports/{id}`, `POST /api/admin/reports/{id}/resolve`, `POST .../dismiss` | 활성 관리자 | 신고 목록·상세·처리·기각 |
| | `GET /api/admin/moderation-actions`, `POST /api/admin/{users\|articles\|comments}/{id}/restore` | 활성 관리자 | 처리 이력 조회 및 숨김·정지 복구 |
| | `GET /api/admin/users`, `POST /api/admin/users/{id}/suspend` | 활성 관리자 | 회원 검색 및 직접 정지 |
| | `POST`/`GET /api/admin/ingestions`, `POST /api/admin/games/sync-igdb`, `POST /api/admin/prices/sync`, `POST /api/admin/sync/full` | 활성 관리자 | Steam·IGDB·가격·통합 동기화 및 이력 조회 |

---

## 4. 설치·실행, 환경변수 및 DB 초기화

### 환경변수 항목
비밀번호·비밀키·토큰은 저장소에 커밋하지 않습니다. [.env.example](.env.example)을 참고해 Docker Compose 실행 시 프로젝트 루트에 `.env` 파일을 생성합니다(`.gitignore`에 포함됨). 로컬 직접 실행(`mvnw`) 시에는 Spring Boot가 `.env`를 자동 로드하지 않으므로 실행 셸에 직접 주입합니다.

| 변수명 | 필수 여부 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `JWT_SECRET` | **필수** | 없음 | 32바이트 이상 난수를 Base64 인코딩한 문자열 (`run-steam.ps1`은 로컬 미설정 시 자동 생성) |
| `APP_PORT` | 선택 (Docker) | `80` | Docker Compose 외부 노출 HTTP 포트 |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | **필수 (Docker)** | `gamenews` / `gamenews` / 없음 | Docker Compose PostgreSQL DB·계정·비밀번호 |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 선택 (직접 실행) | H2 파일 DB / `sa` / 빈 값 | Docker 미사용 시 PostgreSQL 연결용 (`jdbc:postgresql://<호스트>:5432/gamenews`) |
| `ADMIN_EMAIL` | 선택 (1회성) | 빈 값 | 최초 관리자 생성용 이메일 (`ADMIN_PASSWORD`와 함께 설정, 생성 후 제거) |
| `ADMIN_PASSWORD` | 선택 (1회성) | 빈 값 | 최초 관리자 비밀번호 (8자 이상, UTF-8 72바이트 이하) |
| `STEAM_INGESTION_ENABLED` | 선택 | `true` | Steam 공식 공지 수집 활성화 여부 |
| `STEAM_SCHEDULING_ENABLED` | 선택 | `true` | 30분 간격 Steam 예약 수집 활성화 여부 |
| `STEAM_NEWS_COUNT` | 선택 | `20` | 게임당 수집 건수 (1~100) |
| `IGDB_ENABLED` | 선택 | `false` | IGDB 게임·회사 메타데이터 연동 활성화 (`IGDB_CLIENT_ID`, `IGDB_CLIENT_SECRET` 필요) |
| `ITAD_ENABLED` | 선택 | `false` | IsThereAnyDeal 가격 연동 활성화 (`ITAD_API_KEY`, `ITAD_COUNTRY=KR`, `ITAD_ALLOWED_COUNTRIES` 설정 가능) |
| `SYNC_PIPELINE_STARTUP_ENABLED` | 선택 | `true` | 서버 기동 시 통합 수집 파이프라인 자동 실행 여부 |
| `SYNC_GAME_DETAILS_INTERVAL_MS` | 선택 | `43200000` (12시간) | 게임 메타데이터 예약 갱신 간격(ms) |

### 로컬 설치 및 실행 방법

#### 1) 백엔드 실행 (PowerShell 터미널 1)
가장 간단한 방법은 `backend/run-steam.ps1` 사용입니다. JDK 21 탐색과 로컬용 난수 `JWT_SECRET` 생성을 자동으로 처리하고 전체 로그를 `.cache/backend-steam-startup.log`에 남깁니다.

```powershell
cd backend
.\run-steam.ps1
```

오래된 빌드 산출물 때문에 기동에 문제가 있으면 `.\run-steam.ps1 -Clean`으로 실행합니다. 직접 실행하려면 아래처럼 환경변수를 설정한 뒤 실행합니다(새 터미널마다 설정 필요).

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$bytes = New-Object Byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
cd backend
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=steam'
```

#### 2) 프런트엔드 실행 (PowerShell 터미널 2)
```powershell
cd frontend
npm ci
npm run dev
```
- 브라우저에서 `http://127.0.0.1:5173`으로 접속합니다. Vite 개발 서버가 `/api` 요청을 `http://127.0.0.1:8080`으로 프록시합니다.

### DB 초기화 및 초기 데이터 안내
- **자동 스키마 초기화**: 백엔드를 시작하면 Flyway가 `V1`~`V17` 마이그레이션을 순서대로 실행해 모든 테이블·인덱스·제약을 생성하고 Hibernate `ddl-auto: validate`로 검증합니다.
- **로컬 기본 DB 경로**: `backend` 디렉터리에서 실행 시 `backend/data/gamenews.mv.db`에 데이터가 유지됩니다. **같은 파일 DB를 쓰는 백엔드 서버는 하나만 실행**해야 합니다(`The file is locked` 발생 시 기존 서버 종료 후 재실행).
- **초기 뉴스·게임 데이터**: 예시(데모) 글 생성 기능은 제거되었으며(`V5`), 서버 기동 직후 통합 동기화 파이프라인이 기본 5종(Counter-Strike 2, Dota 2, PUBG, ELDEN RING, Baldur's Gate 3)과 등록 게임의 실제 Steam 공식 공지를 자동 수집해 채웁니다. 뉴스 화면에서 Steam 게임을 검색해 선택하면 해당 게임의 공지도 즉시 수집됩니다.
- **최초 관리자 계정 생성**: 일반 회원가입에는 역할 선택이 없습니다. 신뢰할 수 있는 서버 실행 환경에서 1회만 아래처럼 생성한 뒤, 서버를 종료하고 환경변수를 제거해 재시작하세요. (이미 존재하는 `USER` 계정은 `ADMIN`으로 승격하지 않습니다.)

```powershell
$env:ADMIN_EMAIL = 'admin@example.com'
$adminPassword = Read-Host '초기 관리자 비밀번호' -AsSecureString
$env:ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', $adminPassword).Password
cd backend
.\mvnw.cmd spring-boot:run
# 생성 확인 후 Ctrl+C로 종료한 뒤 환경변수 제거
Remove-Item Env:ADMIN_EMAIL, Env:ADMIN_PASSWORD
```

---

## 5. 테스트와 데이터 일관성 검증

### 테스트 실행 명령
```powershell
# 1. 백엔드 전체 단위·통합·마이그레이션 테스트 (H2 + 실제 Spring Security·JPA·Flyway)
cd backend
.\mvnw.cmd test

# 2. 프런트엔드 단위·컴포넌트 테스트 및 프로덕션 빌드 검증
cd ../frontend
npm test
npm run build
```

- **실행 중 서버 대상 HTTP 스모크 테스트** (백엔드·프런트엔드 실행 상태에서 프로젝트 루트에서 실행, 매 실행 시 테스트 계정 1개 생성):
  ```powershell
  node scripts/http-smoke.mjs
  ```
- **외부 실 API 선택 검증** (별도 분리 DB 사용, 평상시 기본 테스트에서는 모의 응답·픽스처 사용):
  - Steam 실호출: `$env:STEAM_LIVE_TEST='true'; .\mvnw.cmd '-Dtest=LiveSteamIngestionTest' test`
  - IGDB 실호출: 인증 환경변수 설정 후 `$env:IGDB_LIVE_TEST='true'; .\mvnw.cmd '-Dtest=LiveIgdbClientTest' test`

### 주요 검증 상황별 확인 근거
| 검증 상황 | 자동화 테스트 검증 내용 |
| --- | --- |
| **정상 처리** | 회원가입·로그인·`/api/me` 복원, Steam 공지 정제·BBCode 렌더링, 게임 카탈로그/상세/가격 조회, 댓글·좋아요·즐겨찾기, 신고 접수·처리·복구 전체 흐름 |
| **인증·권한 위반** | 미인증 401, 변조·만료·잘못된 알고리즘/issuer/audience JWT 거절, 일반 회원의 `/api/admin/**` 접근 403, 타인 댓글 수정/삭제 거절, 정지·권한 회수 직후 기존 토큰 403 차단 |
| **입력·상태 오류** | 알 수 없는 JSON 필드(`role=ADMIN` 주입 등) 400, 비밀번호 바이트 초과·공백 400, 숨김/미존재 기사 404, 종결된 신고 재처리·`DELETED` 댓글 복구·본인/마지막 관리자 정지 거절(409/400) |
| **중복 요청** | 동시 동일 이메일 가입 409, 동일 기사 중복/동시 수집 시 기존 숨김·분류 보존 및 1건 유지, 중복 신고 409, 좋아요·즐겨찾기 반복/동시 요청 멱등성, 일괄 수집 동시 실행 409 |
| **처리 도중 오류·일관성** | `ReportIntegrationTest`·`ModerationRecoveryIntegrationTest`에서 조치 이력 삽입을 강제 실패시켜 기사/댓글/회원 상태와 신고 버전이 함께 롤백됨을 검증. 외부 API 오류 시 기존 정상 데이터·가격 캐시 보존 |

---

## 6. JCloud 배포 및 확인 절차

### 배포 구성 흐름 (Docker Compose · 80포트 기준)
```text
로컬 개발 (구현·테스트) → GitHub (최종 코드·README) → JCloud (Docker Compose: Nginx :80 + Spring Boot + PostgreSQL) → 외부 브라우저 접속
```

`docker-compose.yml`은 `db`(PostgreSQL 16, `pgdata` 영속 볼륨) → `backend`(Spring Boot, `/api/health` 헬스체크) → `frontend`(Nginx 80포트, 정적 파일 서빙 + `/api/` 리버스 프록시) 순서로 기동하며, `db`와 `backend` 포트는 호스트에 노출하지 않고 내부 네트워크에서만 통신합니다.

### 단계별 배포 절차 (Docker Compose 권장)

1. **환경 준비 (JCloud 인스턴스)**
   - Docker Engine 및 Docker Compose Plugin 설치, 방화벽에서 `80`(HTTP)과 SSH 포트만 개방
   - 저장소 클론 후 루트에 `.env` 파일 작성(`.env.example` 복사):
     ```bash
     cp .env.example .env
     # JWT_SECRET 생성 예시: openssl rand -base64 32
     # .env에 JWT_SECRET, POSTGRES_PASSWORD (필요 시 IGDB_*, ITAD_*) 입력
     ```

2. **빌드 및 서비스 실행**
   ```bash
   docker compose up -d --build
   docker compose ps
   docker compose logs -f backend
   ```
   - `frontend`가 호스트 **80포트**(`APP_PORT=80`)로 열리며, Nginx가 정적 화면(`frontend/dist`)을 제공하고 `/api/` 요청을 내부 `backend:8080`으로 프록시합니다.
   - 기동 직후 Flyway(`V1`~`V17`) 마이그레이션과 초기 Steam 공지 수집이 자동 실행됩니다. `curl http://127.0.0.1/api/health`와 `curl http://127.0.0.1/api/system/sync-status`로 상태를 확인합니다.
   - **최초 관리자 계정 1회성 생성**: `.env`에 `ADMIN_EMAIL`·`ADMIN_PASSWORD`를 입력해 `docker compose up -d backend`로 기동한 뒤, 로그인 확인 후 `.env`에서 두 값을 비우고 다시 `docker compose up -d backend`로 재시작합니다.

3. **외부 접속 및 운영 검증**
   - 로컬/서버 스모크 검증(테스트 계정 1개 생성):
     ```bash
     SMOKE_BASE_URL=http://127.0.0.1 node scripts/http-smoke.mjs
     ```
   - 배포 서버가 아닌 다른 컴퓨터의 브라우저에서 `http://<JCloud-IP-또는-도메인>`으로 접속하여 개발자 도구 네트워크 탭의 API 요청이 `localhost`가 아닌 배포 주소의 `/api`로 호출되는지 확인
   - 로그인 → 뉴스 조회·댓글·관심 게임·신고 → 관리자 로그인 → 신고 처리·복구·수집 관리까지 핵심 흐름 동작 및 `docker compose down && docker compose up -d` 재기동 후 DB(`pgdata` 볼륨) 영속성 확인
   - **코드 업데이트 및 DB 백업**:
     ```bash
     # 업데이트 재배포
     git pull && docker compose up -d --build
     # PostgreSQL 백업
     docker compose exec -T db pg_dump -U gamenews gamenews > backup.sql
     ```
   - 도메인이 연결된 운영 환경에서는 앞단에 HTTPS(Nginx+Certbot 또는 Caddy)를 추가하는 것을 권장합니다.

4. **채점 준비**
   - 역할별 테스트 계정(일반 회원 / 관리자) 정보와 배포 접속 주소, 확인 순서는 **저장소가 아닌 LMS 제출란**에 작성하고 채점 기간 동안 서버 실행 상태를 유지합니다.

<details>
<summary>Docker 없이 수동 배포하는 경우</summary>

- **프런트엔드**: `frontend/`에서 `npm ci && npm run build` 후 생성된 `frontend/dist`를 Nginx 정적 루트로 서빙하고 `/api/`를 `http://127.0.0.1:8080`으로 프록시
- **백엔드**: `JWT_SECRET`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` 환경변수를 설정한 뒤 `cd backend && ./mvnw package && java -jar target/game-news-api-0.1.0.jar` 실행

</details>

---

## 상세 문서 안내

| 문서 | 내용 |
| --- | --- |
| [docs/auth-api.md](docs/auth-api.md) | 회원 인증 API 요청·응답, 정지 안내, 오류 코드표 |
| [docs/articles.md](docs/articles.md) | 기사 저장 구조, 조회·과거 공지 API, Steam BBCode 지원 태그 및 보안 정책 |
| [docs/steam-ingestion.md](docs/steam-ingestion.md) | Steam 공식 API 수집·정제·중복/장애 처리·관리자 수집 API |
| [docs/reports.md](docs/reports.md) | 댓글, 뉴스·댓글·사용자 신고, 관리자 처리·복구 및 트랜잭션 검증 |
| [docs/game-bookmarks.md](docs/game-bookmarks.md) | 게임 즐겨찾기, 마이페이지, 관심 게임 뉴스 필터 및 V14 이관 |
| [docs/igdb.md](docs/igdb.md) | IGDB 게임·회사 메타데이터 연동 설정 및 동기화 API |
| [docs/prices.md](docs/prices.md) | IsThereAnyDeal 국가·스토어별 가격 비교 연동 및 캐시 정책 |
| `docs/report.pdf` | 프로젝트 설계·구현·검증 보고서 (최종 제출 시 저장소 포함) |
