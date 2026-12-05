package org.sopt.hashi.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.ReservationType;

/**
 * 예약 상세 응답. 식당 정보는 STANDARD면 실시간 조회 값, ANYWHERE면 저장된 값(일본어명·이미지 null).
 * receivedAt은 접수(생성) 시각, confirmExpectedAt은 접수 + 2일이다.
 * 결제 정보는 생성 시점에 확정된 값 — amount = 기본 수수료({@value Reservation#BASE_FEE}) − usedPoint.
 */
public record ReservationDetailResponse(
        Long reservationId,
        ReservationType reservationType,
        String reserverName,
        ReservationStatus reservationStatus,
        Long restaurantId,
        String restaurantName,
        String restaurantNameJa,
        String restaurantAddress,
        String restaurantImageUrl,
        MediaImage restaurantThumbnailImage,
        LocalDateTime reservedAt,
        int adultCount,
        int teenCount,
        int childCount,
        String requestNote,
        LocalDateTime receivedAt,
        LocalDateTime confirmExpectedAt,
        long usedPoint,
        long amount,
        Instant paymentWaitStartedAt,
        @Schema(description = "입금 기한. 입금 대기 전환 시각부터 24시간입니다. 알림 연동 후에는 입금 안내 앱 알림이 알림함에 처음 저장된 시각부터 24시간으로 한 번 확정될 수 있습니다. 이때 기한은 전환 시각과 저장 시각 사이의 지연만큼 늦춰지며, 최대 21시간까지 늦춰질 수 있습니다. 저장이 기존 기한 3시간 전 이후라면 기한은 바뀌지 않습니다. 확정 후에는 다시 바뀌지 않으며, 경과 후에도 입금 확인이 가능합니다. 입금 대기를 거치지 않은 예약은 null입니다.", nullable = true)
        Instant paymentDeadline) {

    /** 엔티티 + 유형별로 해석된 식당 표시 정보(name·nameJa·address·imageUrl)로 상세 응답을 만든다. */
    public static ReservationDetailResponse of(
            Reservation reservation,
            String restaurantName,
            String restaurantNameJa,
            String restaurantAddress,
            String restaurantImageUrl,
            MediaImage restaurantThumbnailImage
    ) {
        return new ReservationDetailResponse(
                reservation.getId(),
                reservation.getReservationType(),
                reservation.getReserverName(),
                reservation.getReservationStatus(),
                reservation.getRestaurantId(),
                restaurantName,
                restaurantNameJa,
                restaurantAddress,
                restaurantImageUrl,
                restaurantThumbnailImage,
                reservation.getReservedAt(),
                reservation.getAdultCount(),
                reservation.getTeenCount(),
                reservation.getChildCount(),
                reservation.getRequestNote(),
                reservation.getCreatedAt(),
                reservation.confirmExpectedAt(),
                reservation.getUsedPoint(),
                reservation.getAmount().longValueExact(),
                reservation.getPaymentWaitStartedAt(),
                reservation.getPaymentDeadline());
    }

    /** 기존 호출부의 점진 전환용 factory. */
    public static ReservationDetailResponse of(
            Reservation reservation,
            String restaurantName,
            String restaurantNameJa,
            String restaurantAddress,
            String restaurantImageUrl
    ) {
        return of(
                reservation,
                restaurantName,
                restaurantNameJa,
                restaurantAddress,
                restaurantImageUrl,
                null);
    }
}
