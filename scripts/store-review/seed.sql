-- 심사 계정의 첫 로그인 후 테스트용으로 등록한 서로 다른 두 식당을 지정한다.
-- 같은 연결에서 @restaurant_id와 @alternative_id를 지정한다. 실행 절차는 docs/contracts/store-review.md를 참고한다.
-- 운영자 목록, 공개 리뷰·평점·저장 수, 입금 기한 및 방문 알림에 반영된다.
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
START TRANSACTION;

SET @member = NULL;
SELECT u.id INTO @member
FROM auth_account a
JOIN users u ON u.id = a.user_id AND NOT u.deleted
JOIN restaurant r ON r.id = @restaurant_id AND NOT r.deleted
JOIN restaurant alt ON alt.id = @alternative_id AND NOT alt.deleted AND alt.id <> r.id
WHERE a.provider = 'STORE_REVIEW' AND a.provider_user_id = 'primary'
FOR UPDATE;

-- 상태가 바뀌거나 리뷰·저장을 삭제해도 재실행으로 복원하지 않는다.
SET @note = '[스토어 심사 샘플] 식당에 연락하거나 입금하지 마세요.';
SET @seed = IF(EXISTS(SELECT 1 FROM reservation WHERE user_id = @member AND request_note = @note), NULL, @member);
SET @utc = UTC_TIMESTAMP(6);
SET @jst = @utc + INTERVAL 9 HOUR;

INSERT INTO reservation (user_id, reserver_name, reservation_type, restaurant_id, reserved_at,
                         adult_count, teen_count, child_count, request_note, amount, used_point,
                         reservation_status, payment_status, failed_at, payment_wait_started_at,
                         payment_deadline, created_at, updated_at)
WITH samples (restaurant_id, days_out, state, payment) AS (
    SELECT @restaurant_id,  -4, 'VISITED',          'PAID'     UNION ALL
    SELECT @alternative_id, -2, 'VISITED',          'PAID'     UNION ALL
    SELECT @alternative_id,  5, 'CANCELED',         'CANCELED' UNION ALL
    SELECT @restaurant_id,   6, 'CONFIRMED',        'PAID'     UNION ALL
    SELECT @alternative_id,  7, 'FAILED',           'CANCELED' UNION ALL
    SELECT @restaurant_id,   8, 'FAILED',           'CANCELED' UNION ALL
    SELECT @alternative_id,  9, 'AWAITING_PAYMENT', 'PENDING'  UNION ALL
    SELECT @restaurant_id,  10, 'REQUESTED',        'PENDING'
)
SELECT @seed, 'Hashi Demo', 'STANDARD', restaurant_id, TIMESTAMP(DATE(@jst) + INTERVAL days_out DAY, '18:30:00'),
       2, 0, 0, @note, 4000, 0, state, payment,
       IF(state = 'FAILED', @utc, NULL),
       IF(state = 'AWAITING_PAYMENT', @utc - INTERVAL 1 SECOND, NULL),
       IF(state = 'AWAITING_PAYMENT', @utc + INTERVAL 24 HOUR, NULL),
       @jst - INTERVAL IF(days_out < 0, 10, 1) DAY, @jst
FROM samples WHERE @seed IS NOT NULL;

INSERT INTO reservation_alternative_restaurant (reservation_id, display_order, restaurant_id)
SELECT id, 0, @alternative_id FROM reservation
WHERE user_id = @seed AND request_note = @note AND reservation_status = 'FAILED' AND restaurant_id = @restaurant_id;

-- 다른 방문 완료 건은 앱에서 직접 리뷰를 작성할 수 있게 남긴다.
INSERT INTO review (reservation_id, user_id, restaurant_id, rating, content, created_at, updated_at)
SELECT id, @seed, restaurant_id, 4, '스토어 심사를 위한 예시 리뷰입니다. 실제 방문 후기가 아닙니다.', @jst, @jst
FROM reservation
WHERE user_id = @seed AND request_note = @note AND reservation_status = 'VISITED' AND restaurant_id = @restaurant_id;

INSERT INTO review_keyword (review_id, display_order, keyword)
SELECT LAST_INSERT_ID(), 0, 'GOOD_FOR_CONVERSATION' WHERE @seed IS NOT NULL;

UPDATE restaurant
SET rating = ROUND((rating_sum + 4) / (review_count + 1), 1),
    rating_sum = rating_sum + 4, review_count = review_count + 1
WHERE id = @restaurant_id AND @seed IS NOT NULL;

INSERT INTO notification (user_id, type, title, body, target_id, dedup_key, created_at, updated_at)
WITH messages (state, kind, title, body) AS (
    SELECT 'FAILED', 'RESERVATION_UNAVAILABLE', '요청하신 예약은 진행이 어려워요', '다른 시간으로 다시 요청하거나 추천 식당을 확인해 보세요.' UNION ALL
    SELECT 'AWAITING_PAYMENT', 'PAYMENT_REQUESTED', '입금 대기 중이에요', '심사용 예시입니다. 실제로 입금하지 마세요.' UNION ALL
    SELECT 'CONFIRMED', 'RESERVATION_CONFIRMED', '예약이 확정됐어요', '예약 상세에서 방문 일시를 확인해 주세요.' UNION ALL
    SELECT 'REQUESTED', 'RESERVATION_REQUESTED', '예약 요청이 접수되었어요', '예약이 확정되면 다시 알려드릴게요.'
)
SELECT @seed, m.kind, CONCAT('[샘플] ', m.title), m.body, r.id, CONCAT(m.kind, ':', r.id), @jst, @jst
FROM reservation r JOIN messages m ON r.reservation_status = m.state
WHERE r.user_id = @seed AND r.request_note = @note
ORDER BY r.id;

SET @has_collection = EXISTS(SELECT 1 FROM restaurant_collection
                             WHERE user_id = @seed AND name = '가보고 싶은 맛집');
INSERT INTO restaurant_collection (user_id, name, color, visibility, created_at, updated_at)
SELECT @seed, '가보고 싶은 맛집', 'ORANGE', 'PRIVATE', @jst, @jst
WHERE @seed IS NOT NULL AND NOT @has_collection;
SET @collection = (SELECT id FROM restaurant_collection
                   WHERE user_id = @seed AND name = '가보고 싶은 맛집' AND visibility = 'PRIVATE');

-- 이미 다른 컬렉션에 저장했다면 기존 저장과 공개 집계를 그대로 둔다.
SET @saved = EXISTS(
    SELECT 1 FROM saved_restaurant s JOIN restaurant_collection c ON c.id = s.collection_id
    WHERE c.user_id = @seed AND s.restaurant_id = @restaurant_id
);
INSERT INTO saved_restaurant (collection_id, restaurant_id, created_at, updated_at)
SELECT @collection, @restaurant_id, @jst, @jst
WHERE @collection IS NOT NULL AND NOT @saved;
SET @added = ROW_COUNT();
UPDATE restaurant SET save_count = save_count + 1 WHERE id = @restaurant_id AND @added = 1;
UPDATE restaurant_collection SET collection_version = collection_version + 1, updated_at = @jst
WHERE id = @collection AND @added = 1;

SET @has_history = EXISTS(SELECT 1 FROM recent_restaurant WHERE user_id = @seed);
INSERT INTO recent_restaurant (user_id, restaurant_id, viewed_at)
SELECT @seed, id, @utc - INTERVAL IF(id = @restaurant_id, 0, 1) MINUTE
FROM restaurant
WHERE id IN (@restaurant_id, @alternative_id) AND @seed IS NOT NULL AND NOT @has_history;

COMMIT;
SELECT CASE WHEN @member IS NULL THEN 'Check review login and two active restaurant IDs'
            WHEN @seed IS NULL THEN 'Already seeded'
            ELSE 'Seeded' END AS result;
