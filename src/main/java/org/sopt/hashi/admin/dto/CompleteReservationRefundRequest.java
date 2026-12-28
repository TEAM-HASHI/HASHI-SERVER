package org.sopt.hashi.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 어드민 환불 완료 처리 요청 — 운영이 예약자에게 송금을 마친 실제 환불 금액을 입력한다. */
public record CompleteReservationRefundRequest(
        @Schema(description = "실제로 송금한 환불 금액(원). 1원 이상, 해당 예약의 수수료(amount) 이하입니다. 이 금액이 예약자의 환불 완료 알림에 그대로 표시됩니다.", example = "4000")
        @NotNull(message = "환불 금액은 필수입니다")
        @Positive(message = "환불 금액은 1원 이상이어야 합니다") Long refundedAmount) {
}
