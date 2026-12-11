# 글 저장·조회 확인

## 실행과 확인 순서

1. `backend`에서 `.\run-steam.ps1`로 API를 실행합니다. JDK 21과 로컬 실행용 JWT 키를 준비하고 Steam 수집 프로필을 활성화합니다.
2. `frontend`에서 `npm run dev`를 실행하고 [로컬 화면](http://127.0.0.1:5173)을 엽니다.
3. 첫 화면에서 로그인 없이 공개 뉴스 목록을 엽니다.
4. 서버 기동 약 10초 후 첫 Steam 수집을 시작합니다. 수집에 실패하면 관리자의 수집 이력을 확인합니다.
5. 제목을 선택하면 서버에서 상세 본문·게임·출처·발행 시각·썸네일을 읽어 표시합니다. 시간은 한국 시간이며 원문 링크로 Steam 공지를 열 수 있습니다.
6. 제목을 검색하고 게임을 필터링합니다. **Steam 전체 게임 검색**에서 게임을 고르면 서버가 공지를 즉시 수집합니다. Steam에서 정상 응답을 받은 게임은 드롭다운에 추가됩니다. 공개된 공지가 없으면 빈 목록을 표시합니다. 검색 조건과 페이지는 새로고침해도 유지됩니다.
7. API 서버를 종료했다가 같은 DB로 다시 실행하고 글 수와 ID가 유지되는지 확인합니다. 브라우저 새로고침은 현재 탭의 토큰으로 `/api/me`를 호출해 인증을 복원합니다. 토큰이 만료되었거나 서버의 JWT 키가 바뀌었다면 재로그인합니다.

데모 생성 기능은 제거했으며 기존 예시 글은 V5 마이그레이션에서 삭제합니다. 실제 수집·스케줄러 설정은 [2단계 수집 가이드](steam-ingestion.md)를 참고하세요.

## 저장 구조

`games`는 내부 ID와 Steam AppID, `sources`는 출처 코드·이름, `articles`는 출처/게임 FK·외부 ID·제목·본문·원문 주소·발행/저장 시각·공개 상태·데모 여부를 저장합니다. 게임 연결이 없으면 미분류입니다. 외부 ID는 숫자 변환 없이 문자열로 저장합니다.

`ArticleStore.store(Draft)`는 서버 내부 수집용 서비스입니다. 입력의 필수값·길이·참조 대상·HTTP(S) 원문 주소를 검사하고 신규 글을 `PUBLISHED`로 저장합니다. `(source_id, external_key)` 유일 제약으로 중복·동시 저장을 막고, 기존 글의 내용·게임 연결·`HIDDEN` 상태를 변경하지 않습니다. 일반 회원용 글 작성 API는 없습니다. 2단계에서 발췌·썸네일·버전을 추가했으며 V4가 기존 `external_id`의 이름을 `external_key`로 이관합니다.

## 조회 API

뉴스와 게임 조회 API는 인증 헤더 없이 호출할 수 있습니다. 토큰을 보내는 경우 유효하지 않은 토큰은 401, 정지 회원 토큰은 403입니다. 회원 인증이 실패하면 브라우저는 현재 뉴스 주소에서 비회원으로 다시 조회합니다.

| 메서드·경로 | 응답 |
| --- | --- |
| `GET /api/articles?page=0&size=20&steamAppId=105600&gameId=12&q=patch&onlyBookmarkedGames=false` | 필요 시 선택 Steam 게임을 수집한 뒤 `items`, `page`, `size`, `totalElements`, `totalPages`, 과거 뉴스 상태 반환 |
| `GET /api/articles/{id}` | `id`, `title`, `body`, `bodyFormat`, `bodyBbcode`, `game`, `source`, `originalUrl`, `publishedAt`, `createdAt`, `demo` |
| `GET /api/games` | 내부 ID·게임명·Steam AppID 목록 |
| `GET /api/games/steam?q=Terraria&page=0` | Steam 게임명·AppID, 페이지 정보. Steam 상점 조회 실패 시 503 |

`demo` 필드는 이전 API 클라이언트 호환을 위해 유지하며 모든 응답에서 `false`를 반환합니다. 새 기능의 분기나 화면 표시에는 사용하지 않습니다.

목록 항목은 상세의 본문 대신 `excerpt`를 포함합니다. 검색은 제목 부분 일치이며 대소문자를 구분하지 않고 `%`, `_`, `!`도 실제 문자로 검색합니다. `page`는 0부터, `size`는 1–50(기본 20), `q`는 최대 100자입니다. 프런트엔드는 페이지당 10건을 요청합니다. 발행 시각 내림차순, 같은 시각에서는 내부 ID 내림차순으로 정렬합니다. 잘못된 인자는 400 `INVALID_PARAMETER`, 빈 검색 결과는 200과 빈 `items`입니다.

`PUBLISHED`만 목록·상세에 노출합니다. 게임 필터는 내부 `gameId` 또는 `steamAppId`로 적용할 수 있습니다. 게임 연결이 없는 글은 전체 목록에서 ‘미분류’로 표시되고 게임 필터를 선택하면 제외됩니다. 숨김 글과 존재하지 않는 글의 상세는 모두 404 `ARTICLE_NOT_FOUND`이며 화면에서 목록으로 돌아가는 링크를 표시합니다. 본문은 형식 정보와 BBCode 원문이 있으면 아래 렌더러를 사용하고, 없으면 기존 평문으로 표시합니다.

게임을 지정한 조회는 직전 수집 결과에 따라 Steam 공지를 갱신합니다. Steam 연결 실패 시 저장된 공개 뉴스만 반환합니다. 동작 기준은 [온디맨드 수집 개선 가이드](https://app.notion.com/p/41dbcc84e50e81b19ea5d50490000c22)입니다.

## 과거 Steam 공지

로그인한 회원은 제목 검색어와 관심 게임 필터를 비우고 게임 하나를 선택한 뒤 마지막 뉴스 페이지에서 **더 이전 뉴스 불러오기**를 사용할 수 있습니다. 새 페이지가 생기면 그 페이지를 열고, 같은 페이지에 들어가는 공지는 현재 페이지에 추가합니다.

공개 뉴스 목록의 `canLoadOlder`, `archiveExhausted`, `archiveGameId`로 과거 공지 버튼을 표시합니다. 실제 수집은 활성 회원의 `POST /api/games/{id}/news/archive?count=20` 요청으로 실행하며 건수 범위는 1~50입니다. 응답에 조회·저장·중복 개수, 소진 여부, 해당 게임의 공개 뉴스 총개수를 포함합니다. 같은 게임의 동시 요청은 하나로 합치며 반복 요청은 5초 간격으로 제한합니다.

V17은 게임별 수집 시각과 소진 상태를 저장합니다. 첫 요청은 해당 게임의 가장 오래된 저장 공지 시각에서 시작하며, 숨긴 공지도 기준 시각에 포함합니다. 다음 요청은 Steam에서 받은 시각을 사용해 이어서 조회합니다. 중복 공지는 기존 저장 경로에서 처리하므로 이미 적용된 숨김과 게임 분류를 보존합니다. [기능 확장 계획 4단계](https://app.notion.com/p/431bcc84e50e817b8c4bdd243a10c723)

## Steam BBCode 원문 표시

기준은 [Steam BBCode 원문 그대로 렌더링 구현 계획](https://app.notion.com/p/430bcc84e50e8169a968fcd62700f675)입니다. 상세 API에 `bodyFormat: "PLAIN" | "STEAM_BBCODE"`, `bodyBbcode: string | null`을 추가합니다. 기존 `body`, 목록의 `excerpt`, 신고 스냅샷에는 평문을 계속 사용하며 목록 응답에는 큰 BBCode 원문을 넣지 않습니다.

`bodyFormat`이 `STEAM_BBCODE`이고 `bodyBbcode`가 있으면 TypeScript 토크나이저·AST 파서와 선언적 React 컴포넌트로 출력합니다. `dangerouslySetInnerHTML`은 사용하지 않습니다. 두 필드가 없거나 평문 형식인 기존 응답은 기존 `body`를 출력합니다. 유효한 본문 이미지에 대표 썸네일과 같은 URL이 포함되어 있으면 상단 대표 이미지의 중복 출력을 생략합니다.

| BBCode | 표시 방식 |
| --- | --- |
| `h1`–`h6`, `p`, `hr` | 기사 제목 아래의 제목 계층, 문단, 구분선 |
| `b`, `i`, `u`, `s`/`strike`, `code`, `noparse` | 인라인 서식과 코드·리터럴 텍스트 |
| `list`, `olist`, `*`, `li` | 순서 없는·있는 목록. 생략된 항목 닫기를 처리 |
| `quote`, `spoiler`, `expand`, `callout` | 작성자 인용, 공개 버튼, 접기·펼치기, 강조 박스 |
| `table`, `tr`, `th`, `td` | 가로 스크롤 가능한 표 |
| `url`, `dynamiclink` | 안전한 외부 링크 |
| `img`, `carousel` | 지연 로드 이미지와 이전·다음 이동 |
| `video` | 재생 조작 버튼이 있는 Steam 영상, 강제 자동재생 없음 |
| `previewyoutube`, `youtube` | 미리보기 이미지·외부 링크. 재생 버튼을 누른 뒤 임베드 로드 |

일반 링크는 인증 정보가 없는 HTTP·HTTPS만 허용합니다. 본문 이미지·영상은 HTTPS와 `steamstatic.com`, `steamusercontent.com` 및 그 하위 호스트, 정확한 `steamcdn-a.akamaihd.net`만 허용합니다. YouTube ID는 11자리 영문·숫자·밑줄·하이픈만 받고 임베드 주소는 `youtube-nocookie.com`으로 고정합니다. 원시 HTML은 서버에서 정규화하고 프런트엔드에서는 React 텍스트 이스케이프와 URL 재검사로 처리합니다. 이미지 로드 실패는 숨기며 표와 미디어는 작은 화면에서도 본문 폭을 넘지 않게 합니다.

이스케이프된 `\[`·`\]`는 문자로 표시하고 `noparse` 내부는 추가 파싱하지 않습니다. 미지원 태그는 마커를 제거하고 안쪽 텍스트를 보존합니다. 파서는 입력 크기 200,000자, 중첩 16단계, AST 노드 5,000개로 제한하며 잘못된 태그로 예외가 나거나 HTML이 실행되는 경로를 만들지 않습니다.

현재 최신 V14 다음 순번으로 `V15__article_bbcode.sql`을 추가했습니다. 기존 행은 `body_format=PLAIN`, `body_bbcode=NULL`이며 이전 마이그레이션은 수정하지 않습니다. 재수집에서 BBCode가 없는 동일 기사에만 두 필드를 원자적으로 채우고 버전을 올립니다. 중복 집계는 유지하며 기존 BBCode·평문·제목·발행 시각·관리자 숨김·게임 분류를 덮어쓰지 않습니다.

번역 기능을 연결할 때는 원문 모드에 BBCode 렌더러를, 번역 모드에는 평문 `body`를 번역한 결과를 사용합니다. 번역 화면은 서식·이미지·영상이 원문에 있음을 안내하고 원문 전환을 제공하는 정책입니다. 이번 변경은 앞서 원상복구한 번역 API를 추가하지 않습니다. 파서의 `mapTextNodes`는 이후 구조 보존 번역에 사용할 수 있는 인터페이스입니다.

### 개발자 직접 확인

자동화 테스트와 프로덕션 빌드는 리팩토링 단계의 검증 게이트에서 실행합니다. 아래 절차는 실 Steam 데이터와 브라우저 동작을 확인할 때 사용합니다.

```powershell
cd backend
.\mvnw.cmd test
cd ../frontend
npm test
npm run build
```

1. 기존 V14 DB에서 V15를 적용하여 평문·제목·발췌·숨김·게임 분류가 유지되고 새 형식은 `PLAIN`인지 확인합니다.
2. Baldur's Gate 3·CS2 등의 공지를 재수집하여 중복 집계가 유지되면서 BBCode만 채워지는지 확인합니다. 숨기거나 분류를 정정한 기사도 같은 상태여야 합니다.
3. 상세 화면에서 제목·강조·목록·표·이미지·Steam 영상·YouTube 프리뷰를 확인합니다. 프리뷰 버튼을 누르기 전에는 YouTube iframe이 없어야 합니다.
4. 캐러셀·스포일러·접기 버튼을 키보드와 마우스로 조작하고, 이미지 실패·모바일 표 넘침·대표 썸네일 중복 억제를 확인합니다.
5. 자동화 테스트에서 악성 URL·원시 스크립트·중첩 상한·깨진 태그·이스케이프 대괄호 회귀를 확인합니다. 기존 평문 기사·목록·신고·좋아요·댓글도 유지되어야 합니다.

## 뉴스 좋아요·게임 즐겨찾기·마이페이지

고도화 계획 5단계에 따라 뉴스 상세에서는 좋아요 수와 본인의 좋아요 여부만 표시합니다. 즐겨찾기는 게임 단위로 전환했으며, **게임** 화면 또는 게임 상세에서 등록·해제합니다. **마이페이지**는 관심 게임의 커버·장르·출시일·현재 최저가·할인율과 최신 뉴스 링크를 최신 저장순으로 표시합니다. 기존 뉴스 즐겨찾기 데이터는 V14에서 같은 회원·게임을 하나로 묶어 이관하며, 게임이 없는 뉴스의 즐겨찾기는 이관하지 않습니다.

| 메서드·경로 | 동작 |
| --- | --- |
| `GET /api/articles/{id}/reactions` | 공개 뉴스의 `likeCount`, `liked`. 비회원의 `liked`는 false |
| `PUT /api/articles/{id}/like` | 활성 회원의 좋아요 추가. 이미 있으면 현재 상태로 200 반환 |
| `DELETE /api/articles/{id}/like` | 좋아요 취소. 이미 없어도 현재 상태로 200 반환 |
| `PUT /api/games/{id}/bookmark` | 활성 회원의 게임 즐겨찾기 추가. 이미 있으면 성공. `{gameId, bookmarked: true}` 반환 |
| `DELETE /api/games/{id}/bookmark` | 게임 즐겨찾기 해제. 이미 없어도 성공. `{gameId, bookmarked: false}` 반환 |
| `GET /api/me/bookmarks?page=0&size=20&country=KR` | 본인의 관심 게임·가격 목록. `bookmarkedAt` 내림차순 |
| `GET /api/games/{id}?country=KR` | 게임 상세·가격과 현재 회원의 `bookmarked` 상태. 비회원은 false |
| `GET /api/games/catalog?page=0&size=20&country=KR` | 게임 목록·가격과 현재 회원의 `bookmarked` 상태 |
| `GET /api/articles?onlyBookmarkedGames=true` | 현재 회원이 즐겨찾기한 게임의 공개 뉴스만 반환. 비회원은 401 |

좋아요 추가는 공개 뉴스만 허용합니다. 기사 행 잠금과 `UNIQUE(user_id, article_id)` 제약을 유지합니다. 게임 즐겨찾기는 게임 존재 여부를 확인하고 `UNIQUE(user_id, game_id)` 제약으로 중복을 막습니다. 회원용 요청은 인증 누락 401, 정지 계정 403이며, 없는 게임은 404 `GAME_NOT_FOUND`입니다. 뉴스의 구 `/bookmark` API와 반응의 `bookmarked` 필드는 제거했습니다. V9 파일은 변경하지 않고 V14에서 `game_bookmarks` 생성·이관 및 구 `bookmarks` 테이블 제거를 처리합니다. 상세 정책과 개발자 직접 확인 절차는 [게임 즐겨찾기 가이드](game-bookmarks.md)를 참고하세요.

## HTTP 검증

API·프런트엔드 서버를 모두 실행한 상태에서 프로젝트 루트에서 다음 명령을 실행합니다. 매번 테스트 회원 1명이 생성됩니다. 비밀번호와 토큰은 출력하거나 파일에 저장하지 않습니다.

```powershell
node scripts/http-smoke.mjs
```

가입·로그인·권한 검사, 목록과 최대 3건의 상세·게임 필터를 확인합니다. 수집된 글이 없으면 인증·빈 목록을 확인합니다.
