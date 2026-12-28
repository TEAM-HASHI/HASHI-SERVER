package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.dto.DepositAccountResponse;

/** 입금 계좌를 입금 대기 예약에만, 세 값이 모두 설정됐을 때만 안내하는지 확인한다(#378). */
class DepositAccountPropertiesTest {

    private static final DepositAccountProperties ACCOUNT =
            new DepositAccountProperties("테스트은행", "000-0000-0000-00", "테스트예금주");

    @Test
    void 입금_대기_예약에는_설정한_은행명_계좌번호_예금주를_안내한다() {
        assertThat(ACCOUNT.visibleFor(ReservationStatus.AWAITING_PAYMENT))
                .isEqualTo(new DepositAccountResponse("테스트은행", "000-0000-0000-00", "테스트예금주"));
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = "AWAITING_PAYMENT", mode = EnumSource.Mode.EXCLUDE)
    void 입금_대기가_아닌_예약에는_입금_계좌를_안내하지_않는다(ReservationStatus status) {
        assertThat(ACCOUNT.visibleFor(status)).isNull();
    }

    @ParameterizedTest
    @CsvSource(value = {
            "NULL, 000-0000-0000-00, 테스트예금주",
            "테스트은행, NULL, 테스트예금주",
            "테스트은행, 000-0000-0000-00, NULL",
            "'  ', 000-0000-0000-00, 테스트예금주",
            "테스트은행, '', 테스트예금주",
            "NULL, NULL, NULL"}, nullValues = "NULL")
    void 세_값_중_하나라도_비어_있으면_입금_대기_예약에도_안내하지_않는다(String bankName, String accountNumber,
                                                String accountHolder) {
        DepositAccountProperties account = new DepositAccountProperties(bankName, accountNumber, accountHolder);

        assertThat(account.configured()).isFalse();
        assertThat(account.visibleFor(ReservationStatus.AWAITING_PAYMENT)).isNull();
    }

    @Test
    void 설정값_앞뒤의_공백은_떼고_안내한다() {
        DepositAccountProperties account = new DepositAccountProperties(" 테스트은행 ", " 000-0000-0000-00\n", " 테스트예금주");

        assertThat(account.visibleFor(ReservationStatus.AWAITING_PAYMENT))
                .isEqualTo(new DepositAccountResponse("테스트은행", "000-0000-0000-00", "테스트예금주"));
    }
}
