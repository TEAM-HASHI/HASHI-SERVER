package org.sopt.hashi.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.ReservationType;

/**
 * 예약 단건 응답(목록·생성·취소). 식당 정보는 STANDARD면 실시간 조회 값, ANYWHERE면 저장된 값(이미지 null).
 * confirmDDay는 진행중(REQUESTED·CONTACTING) 예약만 값이 있고, 예정일 경과 시 음수로 감소한다.
 */
public record ReservationResponse(
        Long reservationId,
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
        Long confirmDDay,
        Instant paymentWaitStartedAt,
        @Schema(description = "입금 기한. 입금 대기 전환 시각부터 24시간입니다. 알림 연동 후에는 입금 안내 앱 알림이 알림함에 처음 저장된 시각부터 24시간으로 한 번 확정될 수 있습니다. 이때 기한은 전환 시각과 저장 시각 사이의 지연만큼 늦춰지며, 최대 21시간까지 늦춰질 수 있습니다. 저장이 기존 기한 3시간 전 이후라면 기한은 바뀌지 않습니다. 확정 후에는 다시 바뀌지 않으며, 경과 후에도 입금 확인이 가능합니다. 입금 대기를 거치지 않은 예약은 null입니다.", nullable = true)
        Instant paymentDeadline) {

    /** 엔티티 + 유형별로 해석된 식당명·대표이미지·주소로 응답을 만든다. */
    public static ReservationResponse of(
            Reservation reservation,
            String restaurantName,
            String restaurantImageUrl,
            MediaImage restaurantThumbnailImage,
            String restaurantAddress
    ) {
        return new ReservationResponse(
                reservation.getId(),
                reservation.getReservationType(),
                reservation.getReserverName(),
                reservation.getRestaurantId(),
                restaurantName,
                restaurantImageUrl,
                restaurantThumbnailImage,
                restaurantAddress,
                reservation.getReservedAt(),
                reservation.getAdultCount(),
                reservation.getTeenCount(),
                reservation.getChildCount(),
                reservation.getRequestNote(),
                reservation.getReservationStatus(),
                reservation.confirmDDay(),
                reservation.getPaymentWaitStartedAt(),
                reservation.getPaymentDeadline());
    }

    /** 기존 호출부의 점진 전환용 factory. */
    public static ReservationResponse of(
            Reservation reservation,
            String restaurantName,
            String restaurantImageUrl,
            String restaurantAddress
    ) {
        return of(reservation, restaurantName, restaurantImageUrl, null, restaurantAddress);
    }
}
