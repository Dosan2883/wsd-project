# 9단계: IGDB 게임·회사 정보

[9~11단계 상세 구현 계획의 9단계](https://app.notion.com/p/42dbcc84e50e81d9af6de4a6e6f024cb)를 기준으로 등록된 게임의 IGDB 정보와 회사 관계를 저장하고 게임 상세 화면에서 제공합니다. RSS 수집과 IsThereAnyDeal 가격 조회는 이 변경의 범위에 포함하지 않습니다.

## 설정과 동작

IGDB 연동은 기본적으로 꺼져 있습니다. 백엔드 실행 환경에서 다음 변수를 설정합니다. `.env.example`은 참고용이며 자동으로 읽지 않습니다.

| 변수 | 기본값 | 설명 |
| --- | --- | --- |
| `IGDB_ENABLED` | `false` | IGDB 동기화 사용 여부 |
| `IGDB_CLIENT_ID` | 빈 값 | Twitch 앱 Client ID |
| `IGDB_CLIENT_SECRET` | 빈 값 | Twitch 앱 Client Secret, 서버 전용 |

키가 없거나 기능이 꺼져 있어도 서버는 기동하고 공개 게임 상세는 DB에 저장된 정보를 반환합니다. 관리자 동기화는 `503`으로 거절합니다. 키와 토큰은 프런트엔드 환경변수에 넣지 않습니다. 외부 요청 실패 시 원문 응답과 자격 증명을 공개 응답에 포함하지 않습니다.

동기화는 서비스에 이미 등록된 게임에만 적용합니다. Steam AppID를 IGDB `external_games`의 Steam 출처와 대조하며 제목 검색으로 게임을 추측하지 않습니다. 대응 결과가 없거나 모호하면 `UNMAPPED`로 보류합니다. 게임 정보는 최대 20개 단위로 조회하며 개발사·배급사·지원 회사 관계를 구분해 저장합니다. 같은 회사가 여러 게임에 참여하거나 한 게임에서 개발사와 배급사를 겸할 수 있습니다.

Twitch 앱 토큰은 서버 메모리에 캐시하고 만료 60초 전에 갱신합니다. IGDB가 `401`을 반환하면 토큰을 무효화한 뒤 한 번만 재발급합니다. IGDB 요청에는 최소 280ms 간격과 동시 요청 2개 제한을 적용합니다. HTTP 리다이렉트는 따라가지 않으며 시간 제한, 응답 크기 제한, 제한된 재시도를 사용합니다. 외부 호출은 DB 트랜잭션 밖에서 처리합니다.

Flyway `V10__igdb_game_metadata.sql`이 기존 `games.igdb_id`를 유지하고 소개, 출시일, 커버, 장르, 플랫폼, 공식 링크, 동기화 상태·시각·오류 요약을 추가합니다. `companies`와 `game_companies`는 회사 및 참여 역할을 저장합니다. 새 마이그레이션을 수정해 재적용하는 대신, 이후 스키마 변경에는 다음 버전의 마이그레이션을 추가합니다.

## API와 화면

| 메서드 | 경로 | 권한 | 동작 |
| --- | --- | --- | --- |
| `GET` | `/api/games/{id}` | 공개 | DB에 저장된 기본 정보, 메타데이터, 회사와 최신 공개 뉴스 5건 조회 |
| `POST` | `/api/admin/games/sync-igdb` | 활성 관리자 | 등록된 게임 전체 동기화 |
| `POST` | `/api/admin/games/{id}/sync-igdb` | 활성 관리자 | 게임 한 건 동기화 |

상세 응답은 `id`, `name`, `steamAppId`, `igdbId`, `summary`, `releaseDate`, `coverUrl`, `genres`, `platforms`, `officialUrl`, `syncStatus`, `syncedAt`, `developers`, `publishers`, `supporting`, `latestNews`를 포함합니다. 회사 목록은 `name`, `websiteUrl`을, 뉴스 목록은 기존 기사 요약 형식을 사용합니다. 공개 상세 조회가 외부 API를 호출하지 않으므로 IGDB 장애 중에도 저장된 게임 정보를 제공합니다.

동기화 응답은 `total`, `synced`, `unmapped`, `failed`, `errors`를 반환합니다. 동시 동기화는 `409`, 없는 게임은 `404`, 비회원 관리자 요청은 `401`, 일반 회원·정지 계정은 `403`입니다. 이미 정상 동기화한 게임의 재동기화가 실패하면 기존 메타데이터·회사 관계·갱신 시각을 유지하고 오류 요약을 기록합니다. 최초 동기화 실패는 `FAILED` 상태로 표시합니다.

기사의 게임 배지 또는 게임 필터의 상세 링크로 `#/games/{id}`에 진입합니다. 게임 소개와 출시일, 장르, 플랫폼, 개발사, 배급사, 관련 뉴스가 표시됩니다. 누락된 항목은 `정보 없음`으로, `PENDING`·`UNMAPPED`는 아직 정보가 연결되지 않았다는 안내로 표시합니다. 커버가 없거나 로드되지 않으면 플레이스홀더를 사용합니다. 외부 링크는 HTTPS만 허용하고 새 창에 `noopener noreferrer`를 적용합니다. 관리자는 수집 관리 화면의 IGDB 동기화 버튼으로 전체 갱신을 실행할 수 있습니다.

## 사람이 수행할 검증

명세 3.7의 지시: **“AI 검증 금지: 아래 테스트 및 검증 작업은 AI가 수행하지 않는다. 검증 실행과 완료 판정은 개발자(사람)가 직접 진행한다.”** 이 변경에서는 검증 코드를 작성하되 테스트·빌드·실호출을 실행하지 않습니다. 아래 항목은 실행 결과가 아닌 수동 확인 목록입니다. 실제 IGDB 응답을 수집한 픽스처와 기본 5종 매핑 실증 자료는 아직 없습니다.

PowerShell에서 개발자가 실행할 명령:

```powershell
cd backend
.\mvnw.cmd test
cd ../frontend
npm test
npm run build
```

- `IgdbIntegrationTest`: DB 캐시 공개 조회·404, 등록 게임 동기화, 회사 역할·공유 회사, 최신 공개 뉴스 5건, 누락값, 미연결, 장애 시 기존 정보 보존, 권한·정지·비활성 503, 동시 실행 409를 확인합니다. Gateway는 모의 응답을 사용하며 실호출 성공을 증명하지 않습니다.
- `IgdbMigrationTest`: V9 데이터 보존, V10 상태 기본값, 복수 NULL 허용, 중복 IGDB ID 차단, 회사 관계 제약과 게임 삭제 시 관계 삭제를 H2 PostgreSQL 모드에서 확인합니다. 실제 PostgreSQL 검증은 별도입니다.
- OAuth·HTTP 단위 테스트와 게임 상세·관리자 화면 테스트의 결과를 함께 확인합니다.
- 환경변수를 비운 채 기동해 P0 인증·Steam 수집·뉴스·댓글·반응·관리 기능이 유지되고 IGDB 수동 요청만 503인지 확인합니다.
- 비밀키를 서버 환경에 주입한 뒤 기본 5종(730, 570, 578080, 1245620, 1086940)의 Steam AppID 매핑과 회사 관계를 실제 IGDB 자료와 대조합니다. 토큰 캐시 재사용, 만료 전 갱신, 401 후 한 번 재발급을 확인합니다.
- 429·5xx·타임아웃·응답 크기 초과를 재현해 제한된 재시도, `Retry-After` 준수, 기존 정상 정보 보존을 확인합니다. API 응답·서버 로그·프런트엔드 번들에 키나 토큰이 포함되지 않는지 확인합니다.
- 누락된 소개·이미지·공식 링크·회사 정보, 빈 최신 뉴스, 안전하지 않은 외부 URL, 잘못된 상세 주소, 요청 중 화면 이동을 확인합니다.
- 실제 응답 픽스처는 비밀키와 토큰을 포함하지 않도록 정리한 뒤 `backend/src/test/resources/fixtures/igdb/`에 수집 일시·출처와 함께 기록합니다. 실제 응답을 얻지 못한 경우 모의 자료를 실호출 자료로 표시하지 않습니다.

`IgdbClientTest`에는 토큰 캐시·만료·401 재발급 한도, AppID 매핑과 모호성, 누락 필드, 회사 역할 병합, HTTPS 링크, 429·5xx·리다이렉트·응답 크기 제한 시나리오를 작성했습니다. 기본 5종 실호출은 서버 인증 정보를 설정한 개발자가 `IGDB_LIVE_TEST=true`로 `LiveIgdbClientTest`를 직접 실행해야 합니다. 해당 테스트가 성공하면 `backend/src/test/resources/fixtures/igdb/live/`에 IGDB 응답과 수집 출처를 기록하며, OAuth 응답과 요청 인증 헤더는 저장하지 않습니다.

외부 API 형식 참고: [IGDB 공식 API 문서](https://api-docs.igdb.com/), [Twitch 앱 토큰 문서](https://dev.twitch.tv/docs/authentication/getting-tokens-oauth/#client-credentials-grant-flow). 웹사이트 유형은 현재 `type.type`을 확장 조회하고, 기존 `category`는 응답 파싱 시에만 호환합니다.

P0 8단계와 JCloud 시연의 완료 여부, 실제 PostgreSQL 적용 결과, 기본 5종 실호출 및 사용자 검증은 코드 작성만으로 완료 처리하지 않습니다.
