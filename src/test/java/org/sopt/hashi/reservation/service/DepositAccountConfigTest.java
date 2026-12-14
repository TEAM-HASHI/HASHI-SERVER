package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.dto.DepositAccountResponse;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 서버 설정값이 입금 계좌로 읽히고, 설정이 없어도 서버가 뜨는지 확인한다(#378). */
class DepositAccountConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DepositAccountConfig.class);

    @Test
    void 설정한_은행명_계좌번호_예금주를_입금_계좌로_읽는다() {
        runner.withPropertyValues(
                        "hashi.reservation.deposit-account.bank-name=테스트은행",
                        "hashi.reservation.deposit-account.account-number=000-0000-0000-00",
                        "hashi.reservation.deposit-account.account-holder=테스트예금주")
                .run(context -> assertThat(context.getBean(DepositAccountProperties.class)
                        .visibleFor(ReservationStatus.AWAITING_PAYMENT))
                        .isEqualTo(new DepositAccountResponse("테스트은행", "000-0000-0000-00", "테스트예금주")));
    }

    @Test
    void 설정이_없거나_비어_있어도_서버는_뜨고_입금_계좌는_안내하지_않는다() {
        runner.run(context -> assertThat(context.getBean(DepositAccountProperties.class).configured()).isFalse());
        runner.withPropertyValues(
                        "hashi.reservation.deposit-account.bank-name=",
                        "hashi.reservation.deposit-account.account-number=",
                        "hashi.reservation.deposit-account.account-holder=")
                .run(context -> assertThat(context).hasNotFailed()
                        .getBean(DepositAccountProperties.class)
                        .extracting(DepositAccountProperties::configured).isEqualTo(false));
    }
}
