package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.reservation.AdminReservationInfo;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;

/**
 * 어드민 예약 단건 응답(목록 항목·상태 변경 결과). 사용자향 예약 응답 필드에 관리용
 * 예약자 ID·결제 정보(usedPoint·amount·paymentStatus)를 더한 구성이다(클라 합의 계약).
 */
public record AdminReservationResponse(
        Long reservationId,
        Long userId,
        ReservationType reservationType,
        String reserverName,
        Long restaurantId,
        String restaurantName,
        String restaurantImageUrl,
        MediaImage restaurantThumbnailImage,
        String restaurantAddress,
        LocalDateTime reservedAt,
        int adultCount,
        int teenCount,
        int childCount,
        String requestNote,
        ReservationStatus reservationStatus,
        PaymentStatus paymentStatus,
        long usedPoint,
        BigDecimal amount,
        Long confirmDDay,
        Instant paymentWaitStartedAt,
        @Schema(description = "입금 기한. 입금 대기 전환 시각부터 24시간입니다. 알림 연동 후에는 입금 안내 앱 알림이 알림함에 처음 저장된 시각부터 24시간으로 한 번 확정될 수 있습니다. 이때 기한은 전환 시각과 저장 시각 사이의 지연만큼 늦춰지며, 저장이 늦을수록 그만큼 늦춰집니다(상한 없음). 확정 후에는 다시 바뀌지 않으며, 경과 후에도 입금 확인이 가능합니다. 입금 대기를 거치지 않은 예약은 null입니다.", nullable = true)
        Instant paymentDeadline,
        @Schema(description = "어드민이 환불 완료 처리하며 입력한 실제 환불 금액(원). 처리하지 않은 예약은 null입니다.", nullable = true)
        BigDecimal refundedAmount,
        @Schema(description = "환불 완료 처리 시각(UTC). 송금 시각이 아니라 어드민이 처리한 시각입니다. 처리하지 않은 예약은 null입니다.", nullable = true)
        Instant refundedAt) {

    public static AdminReservationResponse from(
            AdminReservationInfo info,
            String restaurantImageUrl,
            MediaImage restaurantThumbnailImage
    ) {
        return new AdminReservationResponse(
                info.reservationId(),
                info.userId(),
                info.reservationType(),
                info.reserverName(),
                info.restaurantId(),
                info.restaurantName(),
                restaurantImageUrl,
                restaurantThumbnailImage,
                info.restaurantAddress(),
                info.reservedAt(),
                info.adultCount(),
                info.teenCount(),
                info.childCount(),
                info.requestNote(),
                info.reservationStatus(),
                info.paymentStatus(),
                info.usedPoint(),
                info.amount(),
                info.confirmDDay(),
                info.paymentWaitStartedAt(),
                info.paymentDeadline(),
                info.refundedAmount(),
                info.refundedAt());
    }
}
