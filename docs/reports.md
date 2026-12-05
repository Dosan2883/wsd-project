# 뉴스·댓글·사용자 신고와 관리자 처리

구현 기준은 [개정 계획의 4–6단계](https://app.notion.com/p/41cbcc84e50e81cc9f17d4c607067235)입니다.

## 화면 확인

1. 회원으로 로그인한 뒤 공개 뉴스 상세에서 **뉴스 신고**를 열고 사유를 선택합니다. **내 신고**에서 접수 상태와 처리 사유를 확인할 수 있습니다.
2. 다른 회원이 같은 뉴스를 신고하면 관리자 **신고 관리** 화면에서 대상별 누적 건수를 확인할 수 있습니다. **다수 신고순**을 선택하면 누적 건수가 많은 대상부터 나옵니다.
3. 신고 상세에서 접수 당시 제목·발췌·게임과 현재 상태를 비교합니다. **뉴스 숨김**, **게임 분류 정정**, **기각** 중 하나를 선택하고 처리 사유를 입력합니다.
4. 숨김을 저장하면 같은 뉴스의 접수 중인 신고가 처리 완료로 바뀌고, 뉴스 상세 주소는 404를 반환합니다. 정정하면 같은 신고들이 종결되고 뉴스의 게임 필터가 바뀝니다. 기각은 해당 신고만 종결합니다. 각 조치는 **처리 이력**에 남습니다.
5. 뉴스 상세의 댓글에서 본인 댓글을 수정·삭제할 수 있습니다. 다른 회원의 공개 댓글에서 **댓글 신고** 또는 **사용자 신고**를 선택하면 접수 당시 댓글 원문이 보존됩니다.
6. 관리자는 댓글 신고에서 **댓글 숨김**, 사용자 신고에서 **사용자 정지**를 실행할 수 있습니다. 작성자가 삭제한 댓글은 공개 화면에 삭제 안내만 표시하고, 접수된 사용자 신고의 원문과 정지 처리에는 영향을 주지 않습니다.
7. 관리자 **회원 관리**에서 이메일과 상태로 회원을 검색하고 정지하거나 해제합니다. 정지·해제 사유를 입력해야 하며 본인 관리자 계정과 마지막 활성 관리자는 정지할 수 없습니다.
8. **신고 관리 → 처리 이력**에서 숨김·정지 조치의 복구 버튼을 열고 사유를 입력합니다. 복구는 새 이력으로 기록되고 원래 조치가 연결됩니다. 종결된 신고는 종결 상태를 유지합니다.

## API

| 메서드·경로 | 권한과 동작 |
| --- | --- |
| `POST /api/reports` | 회원. `targetType`은 `ARTICLE`, `COMMENT`, `USER`. `USER`는 `targetId`에 사용자 ID, `evidenceCommentId`에 그 사용자가 작성한 공개 댓글 ID를 보냅니다. 접수 성공은 201 |
| `GET /api/me/reports?page=0&size=20` | 회원. 본인이 제출한 신고만 조회 |
| `GET /api/articles/{id}/comments` | 공개 뉴스의 댓글 목록. `HIDDEN`, `DELETED`에는 본문과 작성자 ID를 반환하지 않음 |
| `POST /api/articles/{id}/comments` | 활성 회원. `body`를 보내고 201 반환 |
| `PATCH /api/comments/{id}` | 작성자. `body`, 선택 `version`으로 수정 |
| `DELETE /api/comments/{id}?version=0` | 작성자. 삭제 상태로 바꾸고 204 반환. `version`은 선택 |
| `GET /api/admin/reports?status=OPEN&sort=MOST_REPORTED` | 관리자. 상태는 `OPEN`, `RESOLVED`, `DISMISSED`, 생략 시 전체. 정렬은 `LATEST` 또는 `MOST_REPORTED` |
| `GET /api/admin/reports/{id}` | 관리자. 접수 당시 `report.targetSnapshot`, 현재 `current`, 누적 `reportCount` 반환 |
| `POST /api/admin/reports/{id}/resolve` | 관리자. `action`, `reason`, `reportVersion`, `targetVersion` 필수. 기존 뉴스 요청은 `articleVersion`도 지원. `RECLASSIFY_ARTICLE`에는 `gameId` 추가 |
| `POST /api/admin/reports/{id}/dismiss` | 관리자. `reason`, `reportVersion`, `targetVersion`으로 기각. 기존 `articleVersion`도 지원 |
| `GET /api/admin/moderation-actions` | 관리자. 조치 종류, 관리자 ID, 사유, 변경 전후 상태 조회 |
| `GET /api/admin/users?q=&status=&page=0&size=20` | 관리자. 이메일 검색과 `ACTIVE`·`SUSPENDED` 상태 필터로 회원 조회 |
| `POST /api/admin/users/{id}/suspend` | 관리자. `{ "reason": "반복적인 정책 위반", "version": 0 }`으로 계정 정지 |
| `POST /api/admin/users/{id}/restore` | 관리자. `reason`, `version`, 선택 `previousActionId`로 정지 해제 |
| `POST /api/admin/articles/{id}/restore` | 관리자. `reason`, `version`, 선택 `previousActionId`로 `HIDDEN → PUBLISHED` 복구 |
| `POST /api/admin/comments/{id}/restore` | 관리자. `reason`, `version`, 선택 `previousActionId`로 `HIDDEN → ACTIVE` 복구. `DELETED`는 409 |

신고 사유는 `WRONG_GAME`, `INAPPROPRIATE`, `SPAM`, `OTHER`이며 상세 내용은 선택입니다. 문자열 상세 내용과 처리 사유는 최대 1,000자입니다. 목록 `page`는 0부터, `size`는 1–50을 허용합니다.

댓글 본문은 공백만 있는 값을 제외한 1–1,000자입니다. `HIDE_COMMENT`는 공개 댓글, `SUSPEND_USER`는 활성 계정의 신고에 사용할 수 있습니다. 정지 사유는 500자 이하입니다. 정지된 계정의 기존 토큰은 다음 보호 요청부터 403을 반환합니다.

직접 관리 API의 대상 버전은 회원 목록의 `version` 또는 조치 이력의 `afterState`에서 확인할 수 있습니다. 이전 화면에서 본 버전으로 재요청하거나 이미 복구된 대상을 다시 복구하면 409를 반환합니다. 복구는 기존 조치를 찾아 자동으로 연결하며, `previousActionId`를 명시하면 대상·조치 일치 여부도 확인합니다. 과거 DB에서 이력 없이 정지된 계정은 정지 해제 사유와 담당자를 새 이력으로 기록합니다.

## 저장과 동시 처리

- V6에서 신고와 처리 이력 테이블을 추가합니다. 접수 시 스냅샷을 기록하고 `(reporter_id, target_type, target_id)` 유일 제약으로 중복 신고를 막습니다. 중복은 409이며 신고 횟수만으로 기사 상태를 바꾸지 않습니다.
- 관리 조치는 기사 행을 잠근 뒤 신고·기사 버전을 확인합니다. 닫힌 신고나 이미 바뀐 버전으로 처리하면 409입니다. 상세를 새로고침한 뒤 현재 상태로 다시 처리할 수 있습니다.
- 숨김·정정은 같은 뉴스의 `OPEN` 신고를 모두 종결합니다. 기사 변경, 신고 종결, 이력은 한 트랜잭션에서 저장됩니다.
- `ReportIntegrationTest`에서 권한과 중복 신고, 다수 신고순, 숨김·정정·기각, 동시 조치를 검증합니다. DB 제약으로 이력 삽입을 강제로 실패시켜 기사 공개 상태와 신고 버전이 롤백되는 것도 확인합니다.
- V7은 댓글을 추가하고 기존 신고와 조치 이력을 보존합니다. `CommentSchemaMigrationTest`는 V6에 저장한 신고와 이력의 ID 및 근거가 이관 뒤에도 유지되는지 확인합니다.
- V8은 기존 이력의 ID와 스냅샷을 유지하면서 복구·직접 계정 조치를 추가합니다. 복구 이력은 `previousActionId`로 원래 조치를 참조합니다. 신고를 거치지 않은 직접 정지 이력의 `reportId`는 비어 있습니다.
- 정지·복구도 대상 변경과 이력 저장을 한 트랜잭션에서 수행합니다. `ModerationRecoveryIntegrationTest`는 기존 토큰 차단·해제, 관리자 보호, 동시 복구, 종결 신고 보존, 이력 저장 실패 시 롤백을 검증합니다.
