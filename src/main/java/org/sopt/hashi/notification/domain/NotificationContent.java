package org.sopt.hashi.notification.domain;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;

/**
 * 사건 하나로 보낼 소식 알림의 내용. 유형별 제목·본문(NOTIFICATION_NEWS §4.1)과 이동 대상, 같은 사건의 알림이
 * 다시 생기지 않게 하는 사건 키를 여기서 정한다. 푸시도 같은 제목·본문을 쓴다.
 *
 * <p>사건 키는 {@code 유형:대상 ID}다 — 같은 예약에서 같은 유형의 알림은 한 번만 생긴다. 어드민이 예약을 `연락 중`으로
 * 되돌렸다가 다시 바꿔도 알림은 처음 한 번만 간다. 포인트 지급은 예약이 아니라 리뷰가 사건의 단위다. 환불 완료만
 * 포인트 반환과 현금 환불이 따로 생길 수 있어 현금 환불의 키를 구분한다({@link #refundCompleted}).
 *
 * <p>날짜·시간은 {@code 11월 12일 오후 7시 30분}으로 쓰고 정각이면 분을 뺀다. 방문 일시는 식당 현지(일본) 시각 그대로,
 * 입금 기한은 한국 시각으로 쓴다. 입금 기한을 `내일`·`오늘`로 쓰지 않는 것은 알림이 발송 당시 문구로 남아 다음 날
 * 알림함에서도 맞는 말이어야 하기 때문이다.
 *
 * @param targetId 알림이 가리키는 대상의 ID(예약). 대상이 없는 유형이면 null
 */
public record NotificationContent(NotificationType type, String title, String body, Long targetId, String dedupKey) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final String CASH_REFUND_KEY_SUFFIX = ":CASH";

    public static NotificationContent reservationRequested(long reservationId) {
        return ofReservation(NotificationType.RESERVATION_REQUESTED, reservationId,
                "예약 요청이 접수되었어요", "예약이 확정되면 다시 알려드릴게요.");
    }

    /** @param visitAt 새로 요청한 방문 일시(일본 시각) */
    public static NotificationContent reservationRerequested(long reservationId, String restaurantName,
                                                             LocalDateTime visitAt) {
        return ofReservation(NotificationType.RESERVATION_REREQUESTED, reservationId,
                "새 시간으로 예약 요청이 접수됐어요", tagged(restaurantName, dateTime(visitAt)));
    }

    public static NotificationContent reservationContacting(long reservationId, String restaurantName) {
        return ofReservation(NotificationType.RESERVATION_CONTACTING, reservationId,
                "식당에 예약을 확인해보고 있어요", tagged(restaurantName, "예약 가능 여부를 확인 중이에요."));
    }

    public static NotificationContent paymentRequested(long reservationId, String restaurantName,
                                                       Instant paymentDeadline) {
        return ofReservation(NotificationType.PAYMENT_REQUESTED, reservationId,
                "예약이 가능해요. 수수료를 입금해 주세요", tagged(restaurantName, deadline(paymentDeadline)));
    }

    /** 입금 안내 알림의 사건 키 — 알림을 만들기 전에 이미 보낸 안내가 있는지 찾을 때 쓴다. */
    public static String paymentRequestedKey(long reservationId) {
        return NotificationType.PAYMENT_REQUESTED.name() + ":" + reservationId;
    }

    public static NotificationContent paymentDeadlineReminder(long reservationId, String restaurantName,
                                                              Instant paymentDeadline) {
        return ofReservation(NotificationType.PAYMENT_DEADLINE_REMINDER, reservationId,
                "입금 기한이 3시간 남았어요", tagged(restaurantName, deadline(paymentDeadline)));
    }

    /**
     * 환불 완료. 현금으로 돌려준 금액이 있으면 포인트를 함께 썼더라도 환불 금액만 안내하고, 현금 환불 없이 포인트만
     * 돌려줬으면 포인트 반환으로 안내한다. 둘 다 없으면 보낼 알림이 없다.
     *
     * <p>포인트 반환은 취소·실패 때, 현금 환불은 어드민이 환불 완료 처리할 때 생기는 서로 다른 사건이라 한 예약에서 둘 다
     * 나갈 수 있다. 현금 환불 알림의 사건 키에 {@code :CASH}를 붙여, 먼저 나간 포인트 반환 알림 때문에 환불 금액 알림이
     * 중복으로 걸러지지 않게 한다.
     *
     * @param refundedAmount 실제로 환불한 금액(원)
     * @param returnedPoint  돌려준 포인트
     * @throws IllegalArgumentException 환불 금액과 반환 포인트가 모두 0이거나 음수가 있으면
     */
    public static NotificationContent refundCompleted(long reservationId, long refundedAmount, long returnedPoint) {
        if (refundedAmount < 0 || returnedPoint < 0 || (refundedAmount == 0 && returnedPoint == 0)) {
            throw new IllegalArgumentException("환불 알림에는 환불 금액이나 반환 포인트가 있어야 한다");
        }
        if (refundedAmount > 0) {
            NotificationType type = NotificationType.REFUND_COMPLETED;
            return new NotificationContent(type,
                    "예약 수수료 " + number(refundedAmount) + "원이 환불됐어요", "입금하신 계좌로 보내드렸어요.",
                    reservationId, type.name() + ":" + reservationId + CASH_REFUND_KEY_SUFFIX);
        }
        return ofReservation(NotificationType.REFUND_COMPLETED, reservationId,
                "사용한 포인트가 반환됐어요", "예약에 사용한 " + number(returnedPoint) + "P를 돌려드렸어요.");
    }

    /** @param visitAt 확정된 방문 일시(일본 시각) */
    public static NotificationContent reservationConfirmed(long reservationId, String restaurantName,
                                                           LocalDateTime visitAt) {
        return ofReservation(NotificationType.RESERVATION_CONFIRMED, reservationId,
                "입금이 확인되어 예약이 확정됐어요", tagged(restaurantName, dateTime(visitAt)));
    }

    public static NotificationContent reservationUnavailable(long reservationId) {
        return ofReservation(NotificationType.RESERVATION_UNAVAILABLE, reservationId,
                "요청하신 예약은 진행이 어려워요", "다른 시간으로 다시 요청하거나 추천 식당을 확인해 보세요.");
    }

    public static NotificationContent alternativeReservationFailed(long reservationId, String restaurantName) {
        return ofReservation(NotificationType.ALTERNATIVE_RESERVATION_FAILED, reservationId,
                "예약에 실패했어요", tagged(restaurantName, "요청하신 식당에 예약을 시도했지만, 예약이 어려워요"));
    }

    public static NotificationContent visitReminder(long reservationId) {
        return ofReservation(NotificationType.VISIT_REMINDER, reservationId,
                "내일은 식당 방문일이에요!", "방문 전 예약 정보를 다시 확인해 주세요.");
    }

    public static NotificationContent reservationCanceledByUser(long reservationId) {
        return ofReservation(NotificationType.RESERVATION_CANCELED_BY_USER, reservationId,
                "요청하신 예약이 취소되었어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
    }

    public static NotificationContent reservationCanceledByRestaurant(long reservationId) {
        return ofReservation(NotificationType.RESERVATION_CANCELED_BY_RESTAURANT, reservationId,
                "식당 사정으로 예약이 취소됐어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
    }

    public static NotificationContent reservationPaymentExpired(long reservationId) {
        return ofReservation(NotificationType.RESERVATION_PAYMENT_EXPIRED, reservationId,
                "입금 기한이 지나 예약이 취소됐어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
    }

    /** 리뷰 작성 안내. 리뷰 작성 화면이 예약을 기준으로 열리므로 대상은 예약이다. */
    public static NotificationContent reviewRequested(long reservationId) {
        return ofReservation(NotificationType.REVIEW_REQUESTED, reservationId,
                "식사는 어떠셨나요?", "리뷰를 작성하고 포인트 500P를 받아가세요.");
    }

    /** 리뷰 작성 포인트 지급. 마이페이지로 이동하므로 대상이 없고, 리뷰 한 건에 한 번만 보낸다. */
    public static NotificationContent pointRewarded(long reviewId) {
        NotificationType type = NotificationType.POINT_REWARDED;
        return new NotificationContent(type, "포인트 지급이 완료되었어요", "다음 예약에서 사용해보세요!",
                null, type.name() + ":" + reviewId);
    }

    private static NotificationContent ofReservation(NotificationType type, long reservationId,
                                                     String title, String body) {
        return new NotificationContent(type, title, body, reservationId, type.name() + ":" + reservationId);
    }

    private static String tagged(String restaurantName, String text) {
        if (restaurantName == null || restaurantName.isBlank()) {
            throw new IllegalArgumentException("알림에 넣을 식당명이 없다");
        }
        return "[" + restaurantName.strip() + "] " + text;
    }

    private static String deadline(Instant paymentDeadline) {
        return dateTime(LocalDateTime.ofInstant(paymentDeadline, KOREA)) + "까지 입금해 주세요.";
    }

    /** {@code 11월 12일 오후 7시 30분}. 정각이면 분을 빼고, 낮 12시는 `오후 12시`, 자정은 `오전 12시`로 쓴다. */
    private static String dateTime(LocalDateTime value) {
        int hour = value.getHour();
        int displayHour = hour % 12 == 0 ? 12 : hour % 12;
        String text = value.getMonthValue() + "월 " + value.getDayOfMonth() + "일 "
                + (hour < 12 ? "오전 " : "오후 ") + displayHour + "시";
        return value.getMinute() == 0 ? text : text + " " + value.getMinute() + "분";
    }

    private static String number(long value) {
        return String.format(Locale.KOREA, "%,d", value);
    }
}
