package org.sopt.hashi.user.service;

import org.sopt.hashi.auth.AuthAccountPort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;

class SignupPhoneRolloutTest {
    @Test
    void 회원_인증만_켜도_가입_초대_보상은_활성화되지_않는다() {
        var memberOnly = new SignupPhonePolicy(false, true, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "test");
        var signup = new SignupPhoneService(memberOnly, mock(AuthAccountPort.class), null, null, null);
        memberOnly.requireMemberEnabled();
        assertThat(signup.consumeForSignup("01000000000", false)).isNull();
        assertThatThrownBy(() -> signup.consumeForSignup("01000000000", true))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.INVITE_REWARD_UNAVAILABLE);
    }

    @Test
    void 회원_인증이_꺼져_있으면_발급과_확인은_USER_022로_거절한다() {
        var signupOnly = new SignupPhonePolicy(true, false, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "test");
        var member = new MemberPhoneService(null, null, null, signupOnly, null, null, null);
        assertThatThrownBy(() -> member.issue(null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_UNAVAILABLE);
        assertThatThrownBy(() -> member.confirm(UUID.randomUUID(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_UNAVAILABLE);
    }

    @Test
    void 앱_가입은_인증_서비스가_꺼져_있으면_완료할_수_없다() {
        var auth = mock(AuthAccountPort.class);
        when(auth.isAppOnboarding()).thenReturn(true);
        var service = new SignupPhoneService(new SignupPhonePolicy(false, false, "", ""), auth, null, null, null);

        assertThatThrownBy(() -> service.consumeForSignup("01000000000", false))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_UNAVAILABLE);
    }

    @Test
    void 비활성_기간은_코드_없는_기존_가입만_허용한다() {
        var policy = new SignupPhonePolicy(false, false, "", "");
        var service = new SignupPhoneService(policy, mock(AuthAccountPort.class), null, null, null);
        assertThat(service.consumeForSignup("01000000000", false)).isNull();
        assertThatThrownBy(() -> service.consumeForSignup("01000000000", true))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.INVITE_REWARD_UNAVAILABLE);
    }
}
