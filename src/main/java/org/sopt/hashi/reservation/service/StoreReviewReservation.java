package org.sopt.hashi.reservation.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.ReservationType;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;

/** 심사용 접수 내역. 결제 기한이나 입금 계좌를 만들지 않는다. */
record StoreReviewReservation(ReservationDetailResponse detail) {
    static final long SAMPLE_ID = 1L;

    static StoreReviewReservation sample(LocalDate today) {
        var received = today.minusDays(3).atTime(10, 0);
        return new StoreReviewReservation(new ReservationDetailResponse(SAMPLE_ID, ReservationType.ANYWHERE,
                "Hashi Demo", ReservationStatus.CONFIRMED, null, "하시 식당 (샘플)", null, "도쿄도 시부야구 (샘플)",
                null, null, null, null, today.plusDays(7).atTime(18, 30), 2, 0, 0,
                "심사용 예시입니다. 실제 예약은 발생하지 않습니다.", received, received.plusDays(2), 0, 0, null, null, null));
    }

    static StoreReviewReservation requested(long id, ReservationDetailResponse input, LocalDateTime now) {
        return copy(input, id, ReservationStatus.REQUESTED, now, now.plusDays(2));
    }

    StoreReviewReservation canceled() {
        return copy(detail, detail.reservationId(), ReservationStatus.CANCELED,
                detail.receivedAt(), detail.confirmExpectedAt());
    }

    private static StoreReviewReservation copy(ReservationDetailResponse row, long id, ReservationStatus status,
                                               LocalDateTime received, LocalDateTime expected) {
        return new StoreReviewReservation(new ReservationDetailResponse(id, row.reservationType(), row.reserverName(),
                status, row.restaurantId(), row.restaurantName(), row.restaurantNameJa(), row.restaurantAddress(),
                row.restaurantArea(), row.restaurantFoodCategory(), row.restaurantImageUrl(), row.restaurantThumbnailImage(),
                row.reservedAt(), row.adultCount(), row.teenCount(), row.childCount(), row.requestNote(),
                received, expected, row.usedPoint(), row.amount(), null, null, null));
    }

    ReservationResponse summary(LocalDate today) {
        Long dDay = detail.reservationStatus().isInProgress()
                ? ChronoUnit.DAYS.between(today, detail.confirmExpectedAt().toLocalDate()) : null;
        return new ReservationResponse(detail.reservationId(), detail.reservationType(), detail.reserverName(),
                detail.restaurantId(), detail.restaurantName(), detail.restaurantImageUrl(), detail.restaurantThumbnailImage(),
                detail.restaurantAddress(), detail.reservedAt(), detail.adultCount(), detail.teenCount(), detail.childCount(),
                detail.requestNote(), detail.reservationStatus(), dDay, null, null);
    }

    static ReservationListResponse page(List<StoreReviewReservation> rows, Long cursor, int size,
                                        ReservationStatusFilter filter, LocalDate today) {
        var matches = rows.stream()
                .filter(row -> filter == null || filter.statuses().contains(row.detail.reservationStatus())).toList();
        var page = matches.stream().filter(row -> cursor == null || row.detail.reservationId() < cursor)
                .sorted(Comparator.comparingLong((StoreReviewReservation row) -> row.detail.reservationId()).reversed())
                .limit(size + 1L).map(row -> row.summary(today)).toList();
        boolean more = page.size() > size;
        return new ReservationListResponse(more ? page.subList(0, size) : page, matches.size(),
                more ? page.get(size - 1).reservationId() : null, more);
    }
}
