# IsThereAnyDeal 가격·할인 정보

게임 상세는 기준 국가의 현재 최저가, 할인율, 할인 전 정가, 판매 상점과 구매 링크를 표시합니다. 공급자가 명시적으로 현재가와 정가를 모두 0으로 반환하면 무료 플레이로 표시합니다. 가격이 없거나 게임이 미연결이면 해당 상태를 표시합니다. [11단계 구현 계획](https://app.notion.com/p/42dbcc84e50e81d9af6de4a6e6f024cb)

## 활성화

IsThereAnyDeal의 앱 관리에서 앱을 등록하고 API 키를 발급받습니다. API 키는 백엔드 실행 환경의 비밀 저장소나 환경변수에 설정합니다. 백엔드는 요청 헤더 `ITAD-API-Key`로 키를 전송하며, 화면은 가격 데이터 출처와 공급자가 제공한 원래 구매 링크를 표시합니다. [앱 관리](https://isthereanydeal.com/apps/) [공식 API 명세](https://docs.isthereanydeal.com/)

| 환경변수 | 기본값 | 용도 |
| --- | --- | --- |
| `ITAD_ENABLED` | `false` | 가격 조회와 동기화 기능 활성화 |
| `ITAD_API_KEY` | 빈 값 | 서버 전용 API 키 |
| `ITAD_COUNTRY` | `KR` | 게임 상세와 예약 수집의 기준 국가 (`KR` 또는 `US`) |
| `ITAD_SCHEDULING_ENABLED` | `true` | 예약 동기화 활성화 |

로컬에서는 백엔드를 실행할 PowerShell에서 다음 값을 설정합니다. `backend` 디렉터리에서 실행합니다.

```powershell
$env:ITAD_ENABLED = 'true'
$env:ITAD_COUNTRY = 'KR'
$itadKey = Read-Host 'IsThereAnyDeal API 키' -AsSecureString
$env:ITAD_API_KEY = [System.Net.NetworkCredential]::new('', $itadKey).Password
.\run-steam.ps1
```

서버를 시작하면 Flyway가 V12를 적용합니다. 초기 가격을 즉시 채우려면 관리자 로그인 후 **수집 관리 → 전체 가격 정보 동기화**를 실행합니다. 예약 실행은 기동 후 약 1분 뒤 시작하고, 실행 종료 후 기본 6시간 간격으로 기본 국가를 갱신합니다. 재시작 후에도 가격은 DB에 저장되어 있습니다.

## 공개 조회와 관리자 동기화

| 메서드 | 경로 | 동작 |
| --- | --- | --- |
| `GET` | `/api/games/{id}/prices?country=KR` | 비회원도 국가별 DB 캐시를 읽습니다. 생략하면 서버 기본 국가를 사용합니다. |
| `POST` | `/api/admin/prices/sync?country=KR` | 활성 관리자가 등록된 전체 게임을 동기화합니다. 결과에 전체·가격 확인·판매 없음·미연동·실패 건수가 포함됩니다. |
| `POST` | `/api/admin/games/{id}/sync-price?country=KR` | 활성 관리자가 지정한 게임 한 건의 가격을 동기화합니다. |

미지원 국가는 `400`, 없는 게임의 조회는 `404`, 기능 비활성 또는 키 누락 시 수동 동기화는 `503`을 반환합니다. 다른 수동 또는 예약 동기화가 실행 중이면 `409`를 반환합니다. Steam AppID로 확인한 ITAD ID와 국가별 가격을 저장하며, 조회 요청 중에는 외부 API를 호출하지 않습니다.

가격 캐시의 기본 유효 기간은 6시간입니다. 갱신이 실패해도 기존 가격과 마지막으로 확인한 시각을 보존합니다. 6시간이 지난 가격에는 지연 상태를, 72시간 이상 지난 가격에는 만료 상태를 표시합니다. 만료 응답의 금액과 구매 링크는 숨깁니다.

## 개발자 검증

계획 5.7절의 인수 검증과 실호출은 개발자가 진행합니다. 자동화 테스트에는 공식 스키마를 기반으로 만든 합성 응답을 사용합니다.

```powershell
cd backend
.\mvnw.cmd test '-Dtest=Itad*Test'
cd ../frontend
npm test -- GamePriceCard PriceSyncPanel GameDetailPage
```

실 API 응답을 확인할 때는 `KR` 기준으로 3~5개 게임의 매핑·금액·통화·상점을 비교합니다. 재사용할 응답은 키나 요청 헤더를 제외한 JSON 본문을 `backend/src/test/resources/fixtures/itad/`에 보관합니다.
