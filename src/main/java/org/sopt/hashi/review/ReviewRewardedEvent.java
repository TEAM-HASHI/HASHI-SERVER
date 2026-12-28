package org.sopt.hashi.review;

/**
 * 리뷰 보상 지급 이벤트 — 리뷰 작성으로 포인트를 지급한 트랜잭션이 커밋되면 구독 모듈(notification)이 각자 트랜잭션에서
 * 후속 처리를 한다(architecture.md §6). 같은 예약의 리뷰를 다시 써서 보상이 없으면 발행하지 않는다.
 *
 * @param earnedPoint 지급한 포인트
 */
public record ReviewRewardedEvent(long userId, long reviewId, long reservationId, long earnedPoint) {
}
