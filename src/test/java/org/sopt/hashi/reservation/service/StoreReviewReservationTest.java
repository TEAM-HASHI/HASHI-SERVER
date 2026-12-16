package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;

class StoreReviewReservationTest {
    private final LocalDate today = LocalDate.of(2026, 12, 16);
    private final StoreReviewReservation sample = StoreReviewReservation.sample(today);

    @Test
    void 예정_탭과_상세는_같은_샘플을_표시하고_입금_정보를_보내지_않는다() {
        var item = StoreReviewReservation.page(List.of(sample), null, 20, ReservationStatusFilter.UPCOMING, today)
                .reservations().getFirst();
        var detail = sample.detail();
        assertThat(detail.reservedAt()).isEqualTo(item.reservedAt());
        assertThat(detail.restaurantName()).isEqualTo(item.restaurantName());
        assertThat(detail.depositAccount()).isNull();
        assertThat(detail.paymentDeadline()).isNull();
        assertThat(detail.amount()).isZero();
    }

    @Test
    void 상태별_커서는_신청_역순이고_전체_건수는_커서와_무관하다() {
        var first = StoreReviewReservation.requested(2, sample.detail(), today.atStartOfDay());
        var second = StoreReviewReservation.requested(3, sample.detail(), today.atStartOfDay());
        var rows = List.of(first, sample, second);
        var page = StoreReviewReservation.page(rows, null, 1, ReservationStatusFilter.IN_PROGRESS, today);
        assertThat(page.totalCount()).isEqualTo(2);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(3);
        var next = StoreReviewReservation.page(rows, page.nextCursor(), 1, ReservationStatusFilter.IN_PROGRESS, today);
        assertThat(next.totalCount()).isEqualTo(2);
        assertThat(next.reservations().getFirst().reservationId()).isEqualTo(2);
        assertThat(next.hasNext()).isFalse();
        assertThat(next.nextCursor()).isNull();
    }

    @Test
    void 신청은_진행중이고_취소하면_요청_내용은_그대로_취소_탭에_보인다() {
        var row = StoreReviewReservation.requested(2, sample.detail(), today.atStartOfDay());
        assertThat(row.summary(today).reservationStatus()).isEqualTo(ReservationStatus.REQUESTED);
        assertThat(row.summary(today).confirmDDay()).isEqualTo(2);
        var canceled = row.canceled();
        assertThat(canceled.detail().requestNote()).isEqualTo(row.detail().requestNote());
        assertThat(canceled.summary(today).confirmDDay()).isNull();
        var page = StoreReviewReservation.page(List.of(canceled), null, 1, ReservationStatusFilter.CANCELED, today);
        assertThat(page.reservations().getFirst().reservationStatus()).isEqualTo(ReservationStatus.CANCELED);
    }
}
