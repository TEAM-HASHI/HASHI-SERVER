package org.sopt.hashi.notification.domain;

/**
 * 소식 알림 유형(NOTIFICATION_NEWS §4). 클라이언트는 유형과 대상 ID로 이동할 화면을 정한다.
 *
 * <p>푸시 여부는 유형이 정한다 — 예약 요청 접수만 앱 내 알림으로 끝내고, 나머지는 푸시도 보낸다(§5.4).
 */
public enum NotificationType {

    RESERVATION_REQUESTED(false),
    RESERVATION_REREQUESTED(true),
    RESERVATION_CONTACTING(true),
    PAYMENT_REQUESTED(true),
    PAYMENT_DEADLINE_REMINDER(true),
    REFUND_COMPLETED(true),
    RESERVATION_CONFIRMED(true),
    RESERVATION_UNAVAILABLE(true),
    /** 대안으로 제시한 식당에 넣은 예약의 실패 — 대안을 다시 제시하지 않고 예약 상세로 이동한다(§5.5). */
    ALTERNATIVE_RESERVATION_FAILED(true),
    VISIT_REMINDER(true),
    RESERVATION_CANCELED_BY_USER(true),
    RESERVATION_CANCELED_BY_RESTAURANT(true),
    RESERVATION_PAYMENT_EXPIRED(true),
    REVIEW_REQUESTED(true),
    POINT_REWARDED(true);

    private final boolean push;

    NotificationType(boolean push) {
        this.push = push;
    }

    public boolean sendsPush() {
        return push;
    }
}
