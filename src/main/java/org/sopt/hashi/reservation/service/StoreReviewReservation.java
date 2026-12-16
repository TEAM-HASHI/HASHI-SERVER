package org.sopt.hashi.reservation.service;

import java.time.LocalDate;
import java.util.List;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;
import org.sopt.hashi.shared.error.BusinessException;

/** 예약 테이블과 분리한 조회 전용 예시. 관리자 업무, 결제, 방문 리마인더 대상이 되지 않는다. */
record StoreReviewReservation(LocalDate today) {
    private static final long ID = 1L;

    ReservationListResponse list(Long cursor, ReservationStatusFilter filter) {
        boolean matches = filter == null || filter == ReservationStatusFilter.UPCOMING;
        if (!matches || (cursor != null && cursor <= ID)) {
            return new ReservationListResponse(List.of(), matches ? 1 : 0, null, false);
        }
        var row = detail(ID);
        var item = new ReservationResponse(row.reservationId(), row.reservationType(), row.reserverName(),
                null, row.restaurantName(), null, null, row.restaurantAddress(), row.reservedAt(),
                row.adultCount(), row.teenCount(), row.childCount(), row.requestNote(), row.reservationStatus(),
                null, null, null);
        return new ReservationListResponse(List.of(item), 1, null, false);
    }

    ReservationDetailResponse detail(long id) {
        if (id != ID) {
            throw new BusinessException(ReservationErrorCode.NOT_FOUND);
        }
        var received = today.minusDays(3).atTime(10, 0);
        return new ReservationDetailResponse(ID, ReservationType.ANYWHERE, "Hashi Demo", ReservationStatus.CONFIRMED,
                null, "하시 식당 (샘플)", null, "도쿄도 시부야구 (샘플)", null, null, null, null,
                today.plusDays(7).atTime(18, 30), 2, 0, 0, "심사용 예시입니다. 실제 예약은 발생하지 않습니다.",
                received, received.plusDays(2), 0, 0, null, null, null);
    }
}
