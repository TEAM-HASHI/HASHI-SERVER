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
 *
 * <p>입금 안내는 알림을 저장하는 트랜잭션에서 입금 기한을 확정하고 그 기한으로 보낸다(후불 결제 정책: 기한은 입금
 * 안내가 저장된 시각부터 24시간). 이벤트에 실린 기한은 입금 대기 전환 시각 기준의 임시 값이라 문구에 쓰지 않는다.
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
        if (event.step() == ReservationProgressEvent.Step.PAYMENT_REQUESTED) {
            sendPaymentRequested(event);
            return;
        }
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

    /**
     * 입금 기한은 입금 안내가 저장되는 시각부터 센다 — 이벤트에 실린 임시 기한은 쓰지 않고(없어도 된다) 저장하며 확정한
     * 기한으로 보낸다. 문구를 만들 수 없는 식당명은 기한을 확정하기 전에 걸러, 확정 뒤에 실패해 끝없이 재제출되지 않게 한다.
     */
    private void sendPaymentRequested(ReservationProgressEvent event) {
        if (event.restaurantName() == null || event.restaurantName().isBlank()) {
            log.error("입금 안내를 만들 수 없는 이벤트(식당명 없음). reservationId={}", event.reservationId());
            return;
        }
        notificationService.sendPaymentRequested(event.userId(), event.reservationId(), event.restaurantName());
    }

    private static List<NotificationContent> contents(ReservationProgressEvent event) {
        long id = event.reservationId();
        List<NotificationContent> contents = new ArrayList<>();
        contents.add(switch (event.step()) {
            case REQUESTED -> NotificationContent.reservationRequested(id);
            case REREQUESTED -> NotificationContent.reservationRerequested(
                    id, event.restaurantName(), event.reservedAt());
            case CONTACTING -> NotificationContent.reservationContacting(id, event.restaurantName());
            case PAYMENT_REQUESTED -> throw new IllegalStateException("입금 안내는 기한을 확정하며 따로 보낸다");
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
