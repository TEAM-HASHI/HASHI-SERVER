package org.sopt.hashi.reservation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 예약 수수료를 입금할 계좌(RESERVATION_PAYMENT_INFO §4.1). */
public record DepositAccountResponse(
        @Schema(description = "은행명", example = "하시은행")
        String bankName,
        @Schema(description = "계좌번호. 서버에 설정한 표기 그대로 내려줍니다.", example = "000-0000-0000-00")
        String accountNumber,
        @Schema(description = "예금주", example = "하시")
        String accountHolder) {
}
