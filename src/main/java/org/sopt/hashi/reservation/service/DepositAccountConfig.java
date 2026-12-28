package org.sopt.hashi.reservation.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 입금 계좌 설정을 등록한다. 설정이 빠진 채로 뜨면 입금 대기 예약에 계좌가 안내되지 않으므로 기동할 때 알린다. */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DepositAccountProperties.class)
public class DepositAccountConfig {

    DepositAccountConfig(DepositAccountProperties depositAccount) {
        if (!depositAccount.configured()) {
            log.warn("입금 계좌 설정이 없거나 일부만 있어 예약 상세에 입금 계좌를 내려주지 않습니다. "
                    + "HASHI_RESERVATION_DEPOSIT_BANK_NAME, HASHI_RESERVATION_DEPOSIT_ACCOUNT_NUMBER, "
                    + "HASHI_RESERVATION_DEPOSIT_ACCOUNT_HOLDER를 확인하세요.");
        }
    }
}
