package org.sopt.hashi.notification.event;

import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * 예약 진행 이벤트 구독 — 예약 트랜잭션이 커밋된 뒤 별도 트랜잭션에서 예약자에게 소식 알림을 보낸다
 * (architecture.md §6, ADR 0006). 알림은 사건 키로 한 번만 만들어져 Event Publication Registry가 재제출해도 결과가 같다.
 *
 * <p>취소나 실패로 사용 포인트를 되돌렸으면 포인트 반환 알림을 함께 보낸다. 환불 금액을 안내하는 알림은 어드민이
 * 환불 완료 처리한 단계에서 입력된 금액으로 보낸다.
 */
@Slf4j
@Component
public class ReservationProgressListener {

    private final NotificationService notificationService;

    public ReservationProgressListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @ApplicationModuleListener
    public void on(ReservationProgressEvent event) {
        List<NotificationContent> contents;
        try {
            contents = contents(event);
        } catch (IllegalArgumentException e) {
            // 값이 잘못된 이벤트는 다시 받아도 같은 이유로 실패한다 — 재제출이 끝없이 반복되지 않게 여기서 끝낸다
            log.error("예약 진행 알림을 만들 수 없는 이벤트. reservationId={}, step={}",
                    event.reservationId(), event.step(), e);
            return;
        }
        contents.forEach(content -> notificationService.send(event.userId(), content));
    }

    private static List<NotificationContent> contents(ReservationProgressEvent event) {
        long id = event.reservationId();
        List<NotificationContent> contents = new ArrayList<>();
        contents.add(switch (event.step()) {
            case REQUESTED -> NotificationContent.reservationRequested(id);
            case REREQUESTED -> NotificationContent.reservationRerequested(
                    id, event.restaurantName(), event.reservedAt());
            case CONTACTING -> NotificationContent.reservationContacting(id, event.restaurantName());
            case PAYMENT_REQUESTED -> NotificationContent.paymentRequested(
                    id, event.restaurantName(), event.paymentDeadline());
            case CONFIRMED -> NotificationContent.reservationConfirmed(
                    id, event.restaurantName(), event.reservedAt());
            case FAILED -> NotificationContent.reservationUnavailable(id);
            case ALTERNATIVE_FAILED -> NotificationContent.alternativeReservationFailed(id, event.restaurantName());
            case CANCELED_BY_USER -> NotificationContent.reservationCanceledByUser(id);
            case CANCELED_BY_RESTAURANT -> NotificationContent.reservationCanceledByRestaurant(id);
            case PAYMENT_EXPIRED -> NotificationContent.reservationPaymentExpired(id);
            case REFUND_COMPLETED -> NotificationContent.refundCompleted(id, event.refundedAmount(), 0L);
        });
        if (event.returnedPoint() > 0) {
            contents.add(NotificationContent.refundCompleted(id, 0L, event.returnedPoint()));
        }
        return contents;
    }
}
