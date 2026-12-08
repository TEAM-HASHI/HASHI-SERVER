package org.sopt.hashi.admin.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CompleteReservationRefundRequestValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void 환불_금액이_1원_이상이면_받는다() {
        assertThat(validator.validate(new CompleteReservationRefundRequest(1L))).isEmpty();
        assertThat(validator.validate(new CompleteReservationRefundRequest(4_000L))).isEmpty();
    }

    @Test
    void 환불_금액은_필수다() {
        assertThat(validator.validate(new CompleteReservationRefundRequest(null)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("refundedAmount");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, -4_000})
    void 환불_금액이_0원_이하면_거부한다(long refundedAmount) {
        assertThat(validator.validate(new CompleteReservationRefundRequest(refundedAmount)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("refundedAmount");
    }
}
