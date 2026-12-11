# 게임 즐겨찾기 전환 — 고도화 계획 5단계

기준 문서: [서비스 완성도 고도화 계획의 5단계](https://app.notion.com/p/430bcc84e50e81c3baf2d1e06103e8ad).

게임 즐겨찾기 회귀는 백엔드 전체 테스트와 프런트엔드 컴포넌트 테스트에서 확인합니다. 실제 DB 이관은 운영 DB와 분리된 복사본에서 별도로 검증합니다.

## 저장 구조와 이관

`V14__game_bookmarks.sql`은 `game_bookmarks`를 생성하고 기존 `bookmarks`와 기사를 조인하여 게임이 있는 저장 항목을 옮깁니다. 같은 회원이 같은 게임의 뉴스를 여러 번 저장했으면 가장 최근 `created_at`을 보존한 게임 즐겨찾기 한 건으로 통합합니다. 게임이 연결되지 않은 기사는 이관하지 않습니다. 이관 후 구 `bookmarks` 테이블을 삭제합니다. 이미 적용된 `V9__article_reactions.sql`은 수정하지 않습니다.

새 테이블의 유일 제약은 `(user_id, game_id)`이며 회원·게임 삭제 시 해당 즐겨찾기도 삭제됩니다. 저장 시각과 ID를 내림차순으로 정렬하여 같은 시각의 항목도 안정적으로 페이지를 나눕니다. 실행 전 운영 DB 백업과 미분류 기사 즐겨찾기 처리 정책을 개발자가 확인해야 합니다.

## API 계약

| 경로 | 동작 |
| --- | --- |
| `PUT /api/games/{id}/bookmark` | 활성 회원의 게임 즐겨찾기 추가. 중복 요청도 200, `{gameId, bookmarked: true}` |
| `DELETE /api/games/{id}/bookmark` | 활성 회원의 게임 즐겨찾기 해제. 이미 없어도 200, `{gameId, bookmarked: false}` |
| `GET /api/me/bookmarks?page=0&size=20&country=KR` | 본인의 관심 게임 목록. `{items, page, size, totalElements, totalPages}` |
| `GET /api/games/{id}?country=KR` | 기존 게임 상세에 `price`, `bookmarked` 포함 |
| `GET /api/games/catalog?page=0&size=20&country=KR&q=` | 게임·가격·즐겨찾기 상태 페이지 |
| `GET /api/articles?onlyBookmarkedGames=true` | 현재 회원의 관심 게임에 속한 공개 뉴스만 반환 |

마이페이지 항목은 `gameId`, `name`, `englishName`, `steamAppId`, `coverUrl`, `genres`, `releaseDate`, `publishedArticleCount`, `price`, `bookmarkedAt`입니다. 가격은 저장된 배치 조회 결과를 사용하며 GET 요청에서 외부 가격 동기화를 실행하지 않습니다. 판매가를 확인하지 못한 상태는 안내 문구로 표시하고 0원으로 치환하지 않습니다. 카탈로그·마이페이지 목록은 오퍼 개수만 포함하고 게임 상세 가격 API는 `offers` 목록을 반환합니다.

마이페이지와 카탈로그의 `page`는 0부터, `size`는 1–50이며 카탈로그 기본 크기는 24입니다. 가격 지역은 `/api/prices/countries`에서 기본 국가·지원 국가·통화를 조회합니다. 기본 허용 국가는 KR, US, JP, GB, DE, CA, AU이며 `ITAD_ALLOWED_COUNTRIES`로 변경할 수 있습니다. 카탈로그는 `q` 게임명 검색, `genre` 장르 검색, `onSale=true` 할인 필터와 `sort=news_desc`(공개 뉴스 수순), `name_asc`, `release_desc`를 지원합니다. 이전 요청과의 호환을 위해 `onlyDiscounted`도 같은 필터 별칭으로 유지합니다. 가격이 만료되었거나 연동이 비활성이면 할인 게임으로 분류하지 않습니다. 가격·뉴스 수·즐겨찾기 상태는 현재 페이지의 게임 ID로 일괄 조회합니다.

게임 상세와 카탈로그는 공개 조회를 유지합니다. 유효한 회원 토큰을 보내면 해당 회원의 `bookmarked`를 반환하고, 토큰이 없으면 false를 반환합니다. 잘못된 토큰은 401, 정지 회원 토큰은 403입니다. 게임 즐겨찾기 쓰기·마이페이지·관심 게임 뉴스 필터에는 로그인이 필요하며, 없는 게임의 즐겨찾기 요청은 404 `GAME_NOT_FOUND`입니다.

뉴스 반응은 `{likeCount, liked}`만 반환합니다. 뉴스 좋아요 API는 유지하고 `PUT/DELETE /api/articles/{id}/bookmark`와 반응의 `bookmarked` 필드는 제거합니다.

## 화면

- `#/games`: 게임 검색·커버·장르·출시일·현재 가격·뉴스 링크와 게임 즐겨찾기 버튼을 표시합니다.
- `#/games/{id}`: 통합 상세 응답의 가격과 회원 즐겨찾기 상태를 표시합니다. 즐겨찾기 변경 중 중복 클릭을 막고, 화면·토큰 변경 후 도착한 응답은 반영하지 않습니다.
- `#/my-page`: 관심 게임 목록에서 게임 상세와 최신 뉴스로 이동하거나 즐겨찾기를 해제합니다. 해제 후 빈 마지막 페이지는 남아 있는 페이지로 이동합니다.
- `#/articles?onlyBookmarkedGames=true`: 관심 게임의 뉴스만 표시합니다. 검색·게임 변경·페이지 이동·상세 복귀에서도 URL의 필터를 유지합니다. 비회원이 직접 열면 로그인 안내를 표시합니다.
- 뉴스 상세: 좋아요만 표시하며 즐겨찾기는 게임 상세·게임 목록에서 사용합니다.

## 자동화 테스트와 DB 이관 확인

자동화 테스트와 프로덕션 빌드는 루트 README의 검증 게이트에서 실행합니다. 실제 마이그레이션 동작은 운영 DB가 아닌 DB 복사본에서 확인합니다.

```powershell
cd backend
.\mvnw.cmd test
cd ../frontend
npm test
npm run build
```

1. 기존 V13 DB의 복사본에 동일 회원·게임으로 연결된 기사 즐겨찾기 여러 건, 다른 게임·회원 항목, 미분류 기사 항목을 준비합니다. 백엔드 실행 후 V14 이관의 중복 제거·저장 시각 보존·미분류 제외·구 테이블 제거와 기존 좋아요 보존을 확인합니다. H2와 PostgreSQL 환경에서 각각 확인합니다.
2. 비회원 PUT/DELETE/마이페이지/관심 게임 뉴스 필터가 401인지, 정지 이전에 발급한 토큰도 현재 정지 상태에서 403인지 확인합니다. 없는 게임에 대한 PUT/DELETE는 404여야 합니다.
3. 같은 회원·게임의 PUT 요청을 반복·동시에 전송하여 모두 성공하고 DB에는 한 건만 남는지 확인합니다. DELETE 반복 요청도 성공해야 합니다. 서로 다른 회원의 저장·해제와 목록은 독립적이어야 합니다.
4. 회원과 비회원으로 게임 허브·상세를 열어 즐겨찾기 상태가 올바른지 확인합니다. 다른 게임으로 이동하거나 로그아웃한 뒤 이전 저장 응답이 도착해도 상태가 바뀌지 않아야 합니다. 오류 후에는 재시도할 수 있어야 합니다.
5. 마이페이지에 커버·장르·출시일·가격·할인율·공개 뉴스 수·뉴스 링크가 표시되는지 확인합니다. 숨김 기사는 공개 뉴스 수와 목록에서 제외되어야 합니다. 가격 미연결·비활성·판매가 없음 상태도 확인합니다.
6. 관심 게임을 여러 개 저장하고 `onlyBookmarkedGames=true`에 제목 검색·게임 ID·페이지를 조합합니다. 본인이 저장한 게임의 공개 뉴스만 조회되어야 하며, 빈 관심 목록은 빈 뉴스 목록을 반환해야 합니다.
7. 뉴스 좋아요 추가·취소와 댓글·신고가 유지되는지, 뉴스 반응 응답·상세 화면에 구 뉴스 즐겨찾기가 남아 있지 않은지 확인합니다.

주요 화면 회귀 테스트는 `frontend/src/features/games/GameBookmarks.test.tsx`, `frontend/src/features/games/GameBookmarkButton.test.tsx`, `frontend/src/features/games/GameDetailPage.test.tsx`에 있습니다. 백엔드 API·이관 테스트는 `backend/src/test/java/com/gamenews/bookmarks/`, 가격 배치 테스트는 `backend/src/test/java/com/gamenews/pricing/ItadPriceBatchReadTest.java`에 있습니다. 가격 국가와 오퍼 계약은 [가격 연동 가이드](prices.md)를 참고하세요.
