package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.reservation.code.ReservationErrorCode;

class MemberReservationSelectorTest {
    private final CurrentUserProvider user = mock(CurrentUserProvider.class);
    private final ReservationService regular = mock(ReservationService.class);

    private final MemberReservationSelector selector = new MemberReservationSelector();

    @Test
    void 같은_서버에서_로그인에_따라_예약_구현이_달라진다() {
        var review = mock(StoreReviewReservations.class);
        var enabled = Optional.of(review);
        when(user.isStoreReview()).thenReturn(false, true, false);

        assertThat(selector.memberReservations(user, regular, enabled)).isSameAs(regular);
        assertThat(selector.memberReservations(user, regular, enabled)).isSameAs(review);
        assertThat(selector.memberReservations(user, regular, enabled)).isSameAs(regular);
    }

    @Test
    void 심사_저장소가_없으면_일반_예약으로_넘어가지_않는다() {
        when(user.isStoreReview()).thenReturn(true);

        assertThatThrownBy(() -> selector.memberReservations(user, regular, Optional.empty()))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REVIEW_UNAVAILABLE);
        verifyNoInteractions(regular);
    }
}
