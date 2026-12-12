# 마이페이지 이벤트 배너 서버 계약 (#356)

운영자가 어드민에서 이미지 배너를 등록·수정하고, 활성화한 배너만 정한 순서대로 마이페이지에 노출한다.
3초 자동 전환, 수동 전환 후 타이머 재시작, 인디케이터는 앱이 처리한다. 노출 기간(예약 노출)과 배너 삭제는 이 범위에 없다.

## 규칙

- 새 배너는 비활성으로 등록한다. 활성화하면 맨 뒤 순서에 놓인다.
- 활성 배너는 최대 5개다. 5개일 때 추가 활성화는 409 `SUPPORT-010`.
- 활성 배너가 하나뿐이면 비활성화할 수 없다(409 `SUPPORT-011`). 다른 배너를 먼저 활성화한다.
- 비활성화하면 뒤 배너의 순서가 당겨져 순서는 항상 1부터 빈틈없이 이어진다.
- 순서 변경은 현재 활성 배너 ID 전체를 원하는 순서로 보낸다. 그 사이 다른 관리자가 활성 구성을 바꿨다면 409 `SUPPORT-012`이며, 목록을 다시 조회해 재시도한다.
- 이미 활성인 배너의 활성화, 이미 비활성인 배너의 비활성화는 상태를 바꾸지 않고 성공한다(재시도 안전).
- 이동 주소(`linkUrl`)는 선택이다. host가 있는 `http://`·`https://` 절대 주소만, 2000자까지 받는다. 공백과 ASCII가 아닌 문자는 받지 않으므로 한글 등은 퍼센트 인코딩한 주소로 입력한다(위반 시 400 `SUPPORT-009`). 생략하거나 비우면 `null`로 저장하고 앱은 선택해도 이동하지 않는다.
- 활성 배너의 이미지와 주소를 수정해도 활성 상태와 순서는 유지한다.

## 앱 API

`GET /api/v1/event-banners` — 로그인 회원(ROLE_USER). 활성 배너를 노출 순서대로 최대 5개 반환한다.

```json
{
  "code": "SUPPORT-210",
  "message": "이벤트 배너 조회 완료",
  "data": {
    "banners": [
      {
        "bannerId": 12,
        "imageUrl": "https://cdn.example.com/media/renditions/.../864.webp",
        "image": {
          "assetId": "5f0c1c5e-6a55-4c0e-9d1a-1f2e3d4c5b6a",
          "role": "NOTICE_DETAIL",
          "status": "READY",
          "defaultSource": {"url": "https://cdn.example.com/.../864.webp", "width": 864, "height": 154, "mimeType": "image/webp"},
          "sourceSets": [{"mimeType": "image/webp", "candidates": [
            {"url": "https://cdn.example.com/.../432.webp", "width": 432, "height": 77},
            {"url": "https://cdn.example.com/.../864.webp", "width": 864, "height": 154}]}]
        },
        "linkUrl": "https://example.com/events/invite"
      },
      {"bannerId": 9, "imageUrl": "https://cdn.example.com/.../864.webp", "image": {"...": "..."}, "linkUrl": null}
    ]
  }
}
```

- 배열 순서가 노출 순서다. `linkUrl`이 `null`이면 선택해도 이동하지 않는다.
- `imageUrl`은 기본 크기 이미지다. 화면 밀도에 맞추려면 `image.sourceSets`의 후보를 고른다. 이미지는 원본 비율을 유지한다.
- 이미지를 쓸 수 없는 예외 상황에서는 `imageUrl`이 `null`이고, `image`는 `null`이거나 `image.status`가 `READY`가 아니다. `imageUrl`이 `null`인 배너는 건너뛰거나 자리 표시 이미지를 쓴다.
- 활성 배너가 없으면(출시 준비 전) `banners`는 빈 배열이다. 배너 영역을 숨긴다.

## 어드민 API

모두 ROLE_ADMIN. 응답의 배너 객체는 `bannerId/imageAssetId/imageUrl/image/linkUrl/active/displayOrder/createdAt/updatedAt`이며, `displayOrder`는 활성 배너에만 있다(1부터).

| Method | 경로 | 동작 | 성공 코드 |
|---|---|---|---|
| POST | `/api/v1/admin/event-banners` | 비활성 배너 등록 | 201 `ADMIN-217` |
| PUT | `/api/v1/admin/event-banners/{bannerId}` | 이미지·이동 주소 전체 수정 | `ADMIN-218` |
| PUT | `/api/v1/admin/event-banners/{bannerId}/activation` | 활성화(맨 뒤 순서) | `ADMIN-219` |
| DELETE | `/api/v1/admin/event-banners/{bannerId}/activation` | 비활성화 | `ADMIN-220` |
| PUT | `/api/v1/admin/event-banners/active-order` | 활성 배너 순서 변경. 응답은 반영된 활성 목록 | `ADMIN-221` |
| GET | `/api/v1/admin/event-banners?page=0&size=20` | 전체 목록. 활성 배너(노출 순서) 다음에 비활성 배너(최근 등록순). `page`(기본 0), `size`(기본 20, 최대 100). 범위를 벗어난 값은 조정하며 응답 `page`·`size`가 실제 조회한 값이다. 응답 `banners/page/size/totalCount/totalPages` | `COMMON-200` |
| GET | `/api/v1/admin/event-banners/{bannerId}` | 상세 | `COMMON-200` |

오류: 없는 배너 404 `SUPPORT-008`, 이동 주소 형식 오류 400 `SUPPORT-009`, 필수값·길이 오류 400 `COMMON-400`, 이미지 오류는 media 오류 코드(없는 이미지, 다른 관리자의 이미지, 이미 사용 중인 이미지, READY가 아닌 이미지).

### 이미지 등록 순서

배너 이미지는 공지와 같은 이미지 규격을 쓴다. 원본 비율을 유지하고 긴 변을 최대 1296px로 줄인 WebP를 만든다.

1. `POST /api/v1/media/assets`에 `purpose: "NOTICE"`로 업로드 주소를 발급받아 이미지를 올린다(JPG/PNG/WebP, 10 MiB 이하).
2. 업로드 완료를 알리고, 상태 조회로 `READY`가 될 때까지 기다린다.
3. 그 `assetId`를 `imageAssetId`로 보내 배너를 등록하거나 수정한다.

```http
POST /api/v1/admin/event-banners
{"imageAssetId": "5f0c1c5e-6a55-4c0e-9d1a-1f2e3d4c5b6a", "linkUrl": "https://example.com/events/invite"}

PUT /api/v1/admin/event-banners/12
{"imageAssetId": "0b7d0e7a-2f1b-4f0e-8a51-7c3f2a9d4e10", "linkUrl": null}

PUT /api/v1/admin/event-banners/12/activation

PUT /api/v1/admin/event-banners/active-order
{"bannerIds": [12, 9, 15]}

DELETE /api/v1/admin/event-banners/9/activation
```

이미지를 바꾸면 새 이미지를 사용 확정하고 이전 이미지는 사용 해제(RETIRED)한다. 사용 해제한 이미지는 다시 쓸 수 없고 media 보관 정책을 따른다. 저장이 실패하면 두 이미지의 상태와 배너는 바뀌지 않는다.

같은 등록 요청을 다시 보내면 이미지가 이미 사용 중이므로 409(media 오류)로 거절되고 배너는 중복 생성되지 않는다.

## 저장과 동시성

- V66은 V64·V65 다음 순서다. dev DB에는 V64·V65가 이미 적용돼 있으므로, 두 migration 파일이 develop에 같은 이름과 내용으로 반영된 뒤에 병합·배포한다. 그 전에 병합하면 dev 배포 전 migration 순서 검사가 실패한다.
- V66 `support_event_banner`: `display_order`가 있으면 활성 배너이고 그 값이 노출 순서다. `display_order` 유일 제약과 1~5 범위 제약으로 DB가 활성 6개와 순서 중복을 막고, `image_asset_id` 유일 제약으로 한 이미지를 한 배너만 쓴다.
- 활성화·비활성화·순서 변경은 배너 행 전체를 PK 순서로 잠근 뒤 현재 편성을 읽어 판단한다. 동시에 들어온 요청은 차례로 처리되므로 활성 배너가 6개나 0개가 되지 않는다.
- MySQL은 유일 제약을 행마다 바로 검사하므로, 순서를 맞바꿀 때는 같은 트랜잭션에서 바뀌는 행의 순서를 먼저 비운 뒤 새 순서를 쓴다.
- 배너 소속과 순서는 support가 소유하고 media 테이블과 FK·조인으로 묶지 않는다. 이미지 조회는 목록당 한 번의 `MediaPort` 일괄 호출이다.

## 출시 준비

migration은 배너 데이터를 넣지 않는다. 실제 이미지와 이동 주소는 운영자가 준비한다.

1. 서버 배포 후 어드민에서 배너 이미지를 올리고 배너를 등록한다.
2. 등록한 배너를 활성화한다. 첫 활성화는 활성 배너가 없는 상태에서도 가능하다.
3. 앱 목록 API에 배너가 내려오는지 확인한 뒤 앱 화면을 공개한다.

첫 배너를 활성화한 뒤에는 활성 배너가 항상 1개 이상 유지된다.
