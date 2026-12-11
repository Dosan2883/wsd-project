# IsThereAnyDeal 가격·할인 정보

게임 상세는 기준 국가의 최저가와 공식 PC 스토어별 현재가, 정가, 할인율, DRM, 쿠폰, 종료일, 구매 링크를 표시합니다. 스토어마다 가장 저렴한 오퍼를 보여주며 동가에는 할인율이 높은 오퍼를 선택합니다. 현재가와 정가가 모두 0인 경우 무료 플레이로 표시합니다. [기능 확장 계획 3단계](https://app.notion.com/p/431bcc84e50e817b8c4bdd243a10c723)

## 활성화

IsThereAnyDeal의 앱 관리에서 앱을 등록하고 API 키를 발급받습니다. API 키는 백엔드 실행 환경의 비밀 저장소나 환경변수에 설정합니다. 백엔드는 요청 헤더 `ITAD-API-Key`로 키를 전송하며, 화면은 가격 데이터 출처와 공급자가 제공한 원래 구매 링크를 표시합니다. [앱 관리](https://isthereanydeal.com/apps/) [공식 API 명세](https://docs.isthereanydeal.com/)

| 환경변수 | 기본값 | 용도 |
| --- | --- | --- |
| `ITAD_ENABLED` | `false` | 가격 조회와 동기화 기능 활성화 |
| `ITAD_API_KEY` | 빈 값 | 서버 전용 API 키 |
| `ITAD_COUNTRY` | `KR` | 지역을 생략한 조회와 예약 수집의 기본 국가 |
| `ITAD_ALLOWED_COUNTRIES` | `KR,US,JP,GB,DE,CA,AU` | 구매 지역 선택과 가격 조회에 허용할 국가 코드 목록 |
| `ITAD_SCHEDULING_ENABLED` | `true` | 예약 동기화 활성화 |

로컬에서는 백엔드를 실행할 PowerShell에서 다음 값을 설정합니다. `backend` 디렉터리에서 실행합니다.

```powershell
$env:ITAD_ENABLED = 'true'
$env:ITAD_COUNTRY = 'KR'
$itadKey = Read-Host 'IsThereAnyDeal API 키' -AsSecureString
$env:ITAD_API_KEY = [System.Net.NetworkCredential]::new('', $itadKey).Password
.\run-steam.ps1
```

초기 가격을 채우려면 관리자 로그인 후 **수집 관리**에서 지역을 고르고 **전체 가격 정보 동기화**를 실행합니다. 예약 실행은 기본 국가의 가격을 갱신하며 가격은 DB에 저장됩니다.

## 공개 조회와 관리자 동기화

| 메서드 | 경로 | 동작 |
| --- | --- | --- |
| `GET` | `/api/prices/countries` | 비회원도 가격 연동 상태, 서버 기본 국가, 지원 국가별 통화를 조회할 수 있습니다. |
| `GET` | `/api/games/{id}/prices?country=KR` | 국가별 최저가와 스토어별 오퍼를 조회합니다. 캐시가 없거나 유효 기간이 지나면 단건 갱신을 시도합니다. |
| `GET` | `/api/games/{id}?country=KR` | 게임 상세에 같은 국가별 가격을 포함합니다. |
| `POST` | `/api/admin/prices/sync?country=KR` | 활성 관리자가 등록된 전체 게임을 동기화합니다. 결과에 전체·가격 확인·판매 없음·미연동·실패 건수가 포함됩니다. |
| `POST` | `/api/admin/games/{id}/sync-price?country=KR` | 활성 관리자가 지정한 게임 한 건의 가격을 동기화합니다. |

헤더에서 구매 지역을 고르면 게임 목록, 상세, 마이페이지에 적용됩니다. 탭 안에서는 선택을 유지하며 주소에 지원되는 `country` 쿼리가 있으면 해당 값을 우선합니다. 가격은 공급자가 반환한 통화로 표시합니다.

지역을 생략하면 서버 기본 국가를 사용합니다. 미지원 국가는 `400 UNSUPPORTED_PRICE_COUNTRY`, 없는 게임은 `404`, 연동 비활성 또는 키 누락으로 수동 동기화를 할 수 없으면 `503`을 반환합니다. 다른 수동 또는 예약 동기화가 실행 중이면 `409`를 반환합니다.

상세의 단건 갱신은 같은 게임·지역의 동시 요청을 합치고, 서버당 최대 네 건을 동시에 처리합니다. 최대 5초 동안 갱신 결과를 기다리며, 실패하거나 판매 정보가 없으면 같은 게임·지역의 재시도를 잠시 제한합니다. 게임 목록과 마이페이지는 DB에 저장된 가격을 일괄 조회합니다.

가격 데이터는 ITAD `POST /games/prices/v3`에서 가져옵니다. V16은 기존 최저가 요약과 별도로 스토어 가격을 저장합니다. 이전에 저장한 가격은 게임 상세 조회나 가격 동기화 시 스토어별 정보를 채웁니다. 상세 응답의 `offerCount`는 스토어 수이며 `offers`에 각 스토어의 가격이 들어갑니다. 게임 목록과 마이페이지는 스토어 수만 포함합니다.

가격 캐시의 기본 유효 기간은 6시간입니다. 갱신이 실패하면 기존 가격과 스토어 목록, 마지막으로 확인한 시각을 보존합니다. 6시간이 지난 가격에는 지연 상태를, 72시간 이상 지난 가격에는 만료 상태를 표시합니다. 만료 응답의 금액, 구매 링크, 스토어별 오퍼는 숨깁니다.

## 개발자 검증

계획 5.7절의 인수 검증과 실호출은 개발자가 진행합니다. 자동화 테스트에는 공식 스키마를 기반으로 만든 합성 응답을 사용합니다.

```powershell
cd backend
.\mvnw.cmd test '-Dtest=Itad*Test'
cd ../frontend
npm test -- GamePriceCard PriceSyncPanel GameDetailPage
```

실 API 응답을 확인할 때는 `KR` 기준으로 3~5개 게임의 매핑·금액·통화·상점을 비교합니다. 재사용할 응답은 키나 요청 헤더를 제외한 JSON 본문을 `backend/src/test/resources/fixtures/itad/`에 보관합니다.
