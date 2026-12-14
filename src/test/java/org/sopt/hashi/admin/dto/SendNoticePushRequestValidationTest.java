package org.sopt.hashi.admin.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sopt.hashi.support.NoticePushCommand;

class SendNoticePushRequestValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void 본문과_광고성_여부를_받아_발송_명령으로_넘긴다() {
        SendNoticePushRequest request = new SendNoticePushRequest("가".repeat(200), true);

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.toCommand()).isEqualTo(new NoticePushCommand("가".repeat(200), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void 푸시_본문이_비어_있으면_거부한다(String body) {
        assertThat(validator.validate(new SendNoticePushRequest(body, false)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("body");
    }

    @Test
    void 푸시_본문이_200자를_넘으면_거부한다() {
        assertThat(validator.validate(new SendNoticePushRequest("가".repeat(201), false)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("body");
    }

    @Test
    void 광고성_여부를_생략하면_거부한다() {
        assertThat(validator.validate(new SendNoticePushRequest("지금 확인해 보세요", null)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("advertising");
    }
}
