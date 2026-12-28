# 공지사항 서버 계약 (#245)

기획: PLAN SPRINT-001 §9, MYPAGE_NOTICE. 본 PR은 서버 구현이며 프런트 화면·법률 문구·실제 게시·배포는 별도다.

## API
- GET /api/v1/notices?cursor=... : notices, nextCursor, hasNext. 게시일 DESC, ID DESC; 10개.
- GET /api/v1/notices/{id} : 공개 게시 상세. 초안·삭제는 HTTP 404 (SUPPORT-001).
- ADMIN /api/v1/admin/notices : POST 초안 작성, GET ID 내림차순 목록. `page`(기본 0), `size`(기본 20, 최대 100), 응답 `notices/page/size/totalCount/totalPages`.
- ADMIN /{id} : GET 상세, PUT 전체 수정, DELETE soft delete.
- ADMIN /{id}/publication : POST 최초 게시. 재호출은 최초 게시일 유지.

title 1~100자, body 필수(화면에 표시하는 text 합계 최대 10,000 UTF-16 code units; href는 개별 2,000자), imageAssetIds 필수 배열(빈 배열 가능), 최대 10개·중복 금지.
저장하는 JSON은 UTF-8 기준 MEDIUMTEXT 한도(16,777,215 bytes)를 별도로 검사한다.
배포 DB의 `max_allowed_packet`도 이 JSON과 쿼리 부가 데이터를 수용해야 한다. DB 한도가 더 작으면 입력 검증을 통과해도 DB 오류(500)가 발생하므로 배포 전에 확인한다. 이 PR은 서버 설정을 변경하지 않는다.
body는 HTML이 아닌 배열이다. 각 block은 type(PARAGRAPH/BULLET_LIST/ORDERED_LIST)과 items 배열이다.
items의 각 항목은 span 배열이며 span은 text, bold, href(null 허용)를 가진다.
PARAGRAPH는 item 하나만 허용한다. text 줄바꿈은 줄바꿈으로 렌더링하며 text를 innerHTML에 넣지 않는다.
href는 내부 / 경로 또는 host가 있는 http(s)만 허용한다. 내부는 같은 탭, 외부는 새 탭과 noopener/noreferrer를 사용한다.
목록/제목 날짜는 lastModifiedAt을 YYYY.MM.DD로 표현한다. 상세 복귀 스크롤·재시도·뷰어는 클라이언트 책임이다.

공개·관리자 목록은 본문과 이미지 컬렉션을 SQL에서 제외하고 목록에 필요한 메타데이터만 조회한다.
관리자 목록 항목은 `noticeId/title/status/publishedAt/lastModifiedAt/createdAt/updatedAt`이며, `body/images`는 상세에서 조회한다.
관리자 상세 응답의 `createdAt`·`updatedAt`은 JPA Auditing으로 기록한다.
이미지만 추가하거나 순서를 바꾼 경우도 수정 시각을 기록하며, 같은 내용을 다시 저장하면 유지한다.
`publishedAt`은 최초 게시 시각, `lastModifiedAt`은 공개 화면에 표시할 게시 후 수정 시각이다. 초안 수정도 감사 시각에는 남는다.
공개 Response와 관리자 Response를 구분하며 모듈 간에는 NoticeInfo로 전달한다.

## 이미지·원자성
기존 /api/v1/media 업로드 API에서 purpose NOTICE를 사용한다. ADMIN만 허용하며 JPG/PNG/WebP, 각 10 MiB까지다.
READY NOTICE 자산을 저장 시 claim하고 교체·삭제 시 retire한다. 공지 행 잠금, 저장, binding 변경은 같은 transaction이다.
공지 소속·순서는 support가 소유하고 media 엔티티 FK는 없다. 조회는 하나의 bulk MediaPort 호출을 사용한다.
images에는 assetId와 image projection을 순서대로 반환한다. projection이 없거나 READY가 아니면 개별 placeholder를 표시한다.
spec v3 NOTICE_DETAIL은 inside resize로 원본 비율을 유지하고 metadata를 제거한다. v1/v2는 수정하지 않는다.
공지 migration 적용과 새 worker 배포·검증을 마친 후 media config의 현재 spec을 v3/digest로 전환하는 운영 gate가 필요하다.
본 PR은 config 활성화·AWS 호출을 수행하지 않는다. 기존 pipeline 비활성화/v1/v2 환경에서는 NOTICE 발급이 거절된다.

## 유형·읽음 (#346)
기획: NOTIFICATION_NOTICE §4.1. 공지 푸시 발송(§4.3)은 아래 "푸시 발송 (#375)"에서 다룬다.
- `type`: `NOTICE`(공지) / `EVENT`(이벤트) / `UPDATE`(업데이트). 공개 목록·상세, 관리자 목록·상세 응답에 내려준다.
- 관리자 POST·PUT 요청의 `type`은 선택이다. 생략하면 등록은 `NOTICE`, 수정은 기존 유형을 유지한다. 게시 후 유형만 바꿔도 수정으로 기록한다.
- 공개 목록 항목은 `noticeId/type/title/lastModifiedAt/read`다. `read`는 로그인 회원 본인 기준이며 비로그인은 항상 false다.
- 읽음 처리 API는 따로 없다. 로그인 회원(ROLE_USER)이 GET /api/v1/notices/{id}에 성공하면 서버가 기록한다. 목록 조회, 비로그인 조회, 404, 관리자 상세 조회는 기록하지 않는다.
- 만료·무효 토큰으로 조회하면 비로그인으로 처리한다.
- V62: `support_notice.notice_type`(기존 행은 `NOTICE`), `support_notice_read(user_id, notice_id, read_at)` PK (user_id, notice_id). 다시 읽어도 최초 `read_at`을 유지한다.

## 푸시 발송 (#375)
기획: NOTIFICATION_NOTICE §4.3, NOTIFICATION_SETTINGS §4.2~4.3. 푸시 문구와 광고성 지정 방식은 PM 확인(2026-12-14)을 따른다.
- 게시·수정만으로는 푸시가 나가지 않는다. 운영자가 `POST /api/v1/admin/notices/{noticeId}/push`를 호출할 때마다 한 번 발송한다.
- 요청 본문은 `body`(푸시 본문, 필수, 200자 이하)와 `advertising`(광고성 정보 여부, 필수)이다. 푸시 제목은 요청 시점의 공지 제목을 그대로 쓴다.
- 게시된 공지만 보낼 수 있다. 초안은 409 `SUPPORT-013`, 없거나 삭제된 공지는 404 `SUPPORT-001`이다. 성공은 202 `ADMIN-222`이며 발송은 요청 뒤 비동기로 진행된다.
- 같은 공지는 마지막 요청 뒤 1분이 지나야 다시 보낼 수 있다. 그 전의 요청은 409 `SUPPORT-014`로 거절한다. 전체 기기에 나간 푸시는 되돌릴 수 없어, 버튼을 두 번 누르거나 운영자 두 명이 동시에 요청해도 한 번만 받아들이기 위한 서버 판단이다(기획 명세에는 없다). 다른 공지의 요청은 막지 않는다. 푸시가 꺼져 있거나 발송에 실패한 요청도 간격에 포함한다.
- V69: `support_notice.last_push_requested_at`(마지막 요청 시각, 요청한 적 없으면 NULL). 간격 확인과 기록을 한 UPDATE로 처리해 동시 요청 중 하나만 통과한다. 공지 수정 시각(`updatedAt`)은 바꾸지 않는다.
- 대상은 회원이 아니라 기기다. 로그인 여부와 관계없이 전체 알림을 켠 기기에 보내고, `advertising`이 true면 그중 광고성 정보 수신에 동의한 기기에만 보낸다.
- 푸시 data는 `type=SERVICE_NOTICE`, `targetId={공지 ID}`다. 소식 알림과 달리 알림함에 저장하지 않아 `notificationId`는 없다. 앱은 `targetId`의 공지 상세로 이동하고, 로그인 회원의 읽음 처리는 상세 조회가 한다.
- 발송은 notification 모듈이 한다. 푸시가 꺼진 환경(`hashi.notification.push.enabled=false`)에서는 요청이 202로 끝나지만 실제로는 발송되지 않는다.
- 요청 뒤 10분 안에 발송을 시작하지 못한 푸시는 보내지 않는다. 시작한 발송은 10분을 넘겨도 남은 기기까지 보낸다. 일부 기기에 전달한 뒤 실패한 묶음은 다시 보내지 않는다(ADR 0006).

## Migration 적용 순서
현재 develop의 V32(회원 탈퇴) 이후 공지 V36 → V36.1, 약관 V37 순서로 적용한다.
미병합 지도 migration은 V38 이상으로 재번호한 뒤 별도로 적용한다.
V36은 공지와 작성·수정 시각 컬럼을 생성한다. V36.1은 기존 이미지 purpose·role을 보존하면서 NOTICE·NOTICE_DETAIL을 허용한다.
번호 변경 대상은 아직 병합·적용되지 않은 지도 feature migration이다. 공지·약관 번호는 유지하며,
이미 적용한 migration의 SQL이나 checksum은 바꾸지 않는다.

배포 전 대상 DB의 flyway 이력을 확인한다. 이전 feature 번호를 적용한 개인 테스트 DB는 별도 이력 확인이 필요하며,
outOfOrder·repair·baseline으로 자동 우회하지 않는다. 지도 migration은 공지·약관의 선행 조건이 아니다.
