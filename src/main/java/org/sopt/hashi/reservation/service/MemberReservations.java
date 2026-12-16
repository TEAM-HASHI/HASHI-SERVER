package org.sopt.hashi.reservation.service;

import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;

public interface MemberReservations {
    ReservationResponse create(CreateReservationRequest request);

    ReservationResponse createAnywhere(CreateAnywhereReservationRequest request);

    ReservationResponse cancel(Long reservationId);

    ReservationListResponse getMyReservations(Long cursor, Integer size, ReservationStatusFilter filter);

    ReservationDetailResponse getMyReservation(Long reservationId);

    static int normalizeSize(Integer size) {
        return size == null || size < 1 ? 20 : Math.min(size, 100);
    }
}
