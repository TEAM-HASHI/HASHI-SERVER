package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.reservation.dto.ReservationStatusFilter;
import org.sopt.hashi.shared.error.BusinessException;

class StoreReviewReservationTest {
    private final StoreReviewReservation sample = new StoreReviewReservation(LocalDate.of(2026, 12, 16));

    @Test
    void 예정_탭과_상세는_같은_샘플을_표시하고_입금_정보를_보내지_않는다() {
        var item = sample.list(null, ReservationStatusFilter.UPCOMING).reservations().getFirst();
        var detail = sample.detail(item.reservationId());
        assertThat(detail.reservedAt()).isEqualTo(item.reservedAt());
        assertThat(detail.restaurantName()).isEqualTo(item.restaurantName());
        assertThat(detail.depositAccount()).isNull();
        assertThat(detail.paymentDeadline()).isNull();
        assertThat(detail.amount()).isZero();
    }

    @Test
    void 필터와_커서를_적용해도_전체_건수는_커서에_영향받지_않는다() {
        var item = sample.list(null, null).reservations().getFirst();
        var next = sample.list(item.reservationId(), null);
        assertThat(next.totalCount()).isOne();
        assertThat(next.reservations()).isEmpty();
        assertThat(sample.list(null, ReservationStatusFilter.IN_PROGRESS).totalCount()).isZero();
    }

    @Test
    void 다른_예약_번호는_거부한다() {
        assertThatThrownBy(() -> sample.detail(123L)).isInstanceOf(BusinessException.class);
    }
}
