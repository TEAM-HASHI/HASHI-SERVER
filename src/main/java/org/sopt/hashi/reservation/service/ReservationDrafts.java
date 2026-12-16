package org.sopt.hashi.reservation.service;

import java.util.List;
import java.util.Optional;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageSelection;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.restaurant.RestaurantDetailInfo;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;

record ReservationDrafts(RestaurantPort restaurantPort, MediaPort mediaPort) {
    static final String UNKNOWN_RESTAURANT_NAME = "알 수 없는 식당";

    Reservation standard(Long userId, CreateReservationRequest request) {
        if (!restaurantPort.existsById(request.restaurantId())) {
            throw new BusinessException(ReservationErrorCode.RESTAURANT_NOT_FOUND);
        }
        long usedPoint = defaultUsedPoint(request.usedPoint());
        return Reservation.standard(
                userId, request.reserverName(), request.restaurantId(), request.reservedAt(),
                request.adultCount(), request.teenCount(), request.childCount(), request.requestNote(),
                usedPoint, request.amount());
    }

    Reservation anywhere(Long userId, CreateAnywhereReservationRequest request) {
        long usedPoint = defaultUsedPoint(request.usedPoint());
        return Reservation.anywhere(
                userId, request.reserverName(), request.restaurantName(), request.restaurantAddress(),
                request.reservedAt(),
                request.adultCount(), request.teenCount(), request.childCount(), request.requestNote(),
                usedPoint, request.amount());
    }

    /** usedPoint는 선택 필드 — 미전송(null)이면 0(포인트 미사용). */
    private long defaultUsedPoint(Long usedPoint) {
        return (usedPoint == null) ? 0L : usedPoint;
    }

    ReservationDetailResponse detail(Reservation reservation) {
        if (reservation.getReservationType() == ReservationType.ANYWHERE) {
            return ReservationDetailResponse.of(reservation,
                    reservation.getRestaurantName(), null, reservation.getRestaurantAddress(), null);
        }
        Optional<RestaurantDetailInfo> detail = restaurantPort.findDetailById(reservation.getRestaurantId());
        ImageReference imageReference = detail
                .map(RestaurantDetailInfo::thumbnailImageReference)
                .orElse(null);
        MediaImageRequest key = imageReference == null || imageReference.assetId() == null
                ? null : new MediaImageRequest(imageReference.assetId(), MediaImageRole.RESTAURANT_THUMBNAIL);
        var thumbnail = MediaImageSelection.from(imageReference,
                key == null ? null : mediaPort.findImages(List.of(key)).get(key));
        return ReservationDetailResponse.of(reservation,
                detail.map(RestaurantDetailInfo::name).orElse(UNKNOWN_RESTAURANT_NAME),
                detail.map(RestaurantDetailInfo::nameJa).orElse(null),
                detail.map(RestaurantDetailInfo::address).orElse(null),
                detail.map(RestaurantDetailInfo::area).orElse(null),
                detail.map(RestaurantDetailInfo::foodCategory).orElse(null),
                thumbnail.url(),
                thumbnail.image());
    }
}
