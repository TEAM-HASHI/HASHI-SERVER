package org.sopt.hashi.reservation.service;

import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.dto.DepositAccountResponse;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 예약 수수료를 입금받는 계좌. 서비스 전체에 하나이며 값은 저장소에 두지 않고 서버 환경 변수로 넣는다.
 *
 * <p>은행명·계좌번호·예금주 중 하나라도 비어 있으면 설정하지 않은 것으로 본다. 일부만 내려주면 고객이 잘못된 계좌로
 * 입금할 수 있어서다.
 */
@ConfigurationProperties("hashi.reservation.deposit-account")
public record DepositAccountProperties(String bankName, String accountNumber, String accountHolder) {

    public DepositAccountProperties {
        bankName = strip(bankName);
        accountNumber = strip(accountNumber);
        accountHolder = strip(accountHolder);
    }

    /** 세 값이 모두 있어 고객에게 안내할 수 있는지 판단한다. */
    public boolean configured() {
        return !bankName.isEmpty() && !accountNumber.isEmpty() && !accountHolder.isEmpty();
    }

    /**
     * 예약 상태에 따라 안내할 입금 계좌를 돌려준다. 입금을 기다리는 예약에만 안내하고(RESERVATION_PAYMENT_INFO §4.1),
     * 그 밖의 상태이거나 계좌를 설정하지 않았으면 null이다.
     */
    public DepositAccountResponse visibleFor(ReservationStatus status) {
        if (status != ReservationStatus.AWAITING_PAYMENT || !configured()) {
            return null;
        }
        return new DepositAccountResponse(bankName, accountNumber, accountHolder);
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }
}
