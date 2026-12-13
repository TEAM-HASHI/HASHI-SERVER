package org.sopt.hashi.user.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemberPhoneRequestValidationTest {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void 인증할_번호는_생략할_수_있고_보내면_010으로_시작하는_숫자_11자리여야_한다() {
        assertThat(validator.validate(new IssueMemberPhoneChallengeRequest(null))).isEmpty();
        assertThat(validator.validate(new IssueMemberPhoneChallengeRequest("01012345678"))).isEmpty();
        assertThat(validator.validate(new ConfirmMemberPhoneRequest(UUID.randomUUID(), null))).isEmpty();
        for (String invalid : new String[] {"0212345678", "010-1234-5678", "0101234567", "01112345678", ""}) {
            assertThat(validator.validate(new IssueMemberPhoneChallengeRequest(invalid))).hasSize(1);
            assertThat(validator.validate(new ConfirmMemberPhoneRequest(UUID.randomUUID(), invalid))).hasSize(1);
        }
    }
}
