package org.sopt.hashi.reservation;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * 예약 진행 이벤트 — 예약자에게 알릴 만한 진행 단계가 커밋되면 구독 모듈(notification)이 각자 트랜잭션에서 후속 처리를
 * 한다(architecture.md §6). 발행 트랜잭션에 Event Publication Registry 행이 함께 기록돼 리스너가 실패해도 재제출된다.
 *
 * <p>구독 모듈이 예약을 다시 조회하지 않도록 발행 시점의 값을 싣는다. 뒤이어 예약이 바뀌어도 이 사건의 내용은 그대로다.
 *
 * @param restaurantName  발행 시점의 식당명. 등록 식당이 삭제돼 이름을 얻지 못하면 표시용 대체값
 * @param reservedAt      방문 일시(식당 현지 시각)
 * @param paymentDeadline 입금 기한. 입금 대기에 들어간 적이 없으면 null. 입금 요청 단계에서는 전환 시각 기준의 임시 기한이고,
 *                        알림 모듈은 입금 안내를 저장하며 확정한 기한을 쓴다
 * @param returnedPoint   이 사건으로 예약자에게 되돌린 사용 포인트. 없으면 0
 * @param refundedAmount  이 사건으로 기록한 실제 환불 금액(원). 환불 완료 단계가 아니면 0
 */
public record ReservationProgressEvent(
        long reservationId,
        long userId,
        Step step,
        String restaurantName,
        LocalDateTime reservedAt,
        Instant paymentDeadline,
        long returnedPoint,
        long refundedAmount
) {

    /** 환불 금액이 없는 단계의 이벤트. */
    public ReservationProgressEvent(long reservationId, long userId, Step step, String restaurantName,
                                    LocalDateTime reservedAt, Instant paymentDeadline, long returnedPoint) {
        this(reservationId, userId, step, restaurantName, reservedAt, paymentDeadline, returnedPoint, 0L);
    }

    /** 예약자에게 알리는 진행 단계. 어드민이 확정한 예약을 정정하려고 상태를 되돌리는 변경은 단계가 아니다. */
    public enum Step {
        /** 예약 요청 접수. */
        REQUESTED,
        /** 실패한 예약을 같은 식당에 다시 요청해 새 예약 접수(사용자가 고른 새 일시). */
        REREQUESTED,
        /** 식당에 예약 가능 여부를 확인하기 시작함. */
        CONTACTING,
        /** 자리를 확보해 수수료 입금을 요청함. */
        PAYMENT_REQUESTED,
        /** 예약 확정. */
        CONFIRMED,
        /** 식당에서 자리를 확보하지 못함. */
        FAILED,
        /** 실패한 예약에서 대안으로 제시받은 식당에 낸 예약도 자리를 확보하지 못함. */
        ALTERNATIVE_FAILED,
        /** 예약자가 직접 취소함. */
        CANCELED_BY_USER,
        /** 어드민이 취소함(식당 사정). */
        CANCELED_BY_RESTAURANT,
        /** 입금 기한이 지나 어드민이 취소함. */
        PAYMENT_EXPIRED,
        /** 운영이 송금한 환불을 어드민이 환불 완료로 기록함. */
        REFUND_COMPLETED
    }
}
