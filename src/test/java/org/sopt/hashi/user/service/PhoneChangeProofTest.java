package org.sopt.hashi.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.UserRepository;

class PhoneChangeProofTest {
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String NEW_PHONE = "01022223333";

    private final PhoneChallengeService challenges = mock(PhoneChallengeService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PhoneChangeProof proof = new PhoneChangeProof(new SignupPhonePolicy(false, true, KEY, "test"), challenges, users);

    @Test
    void 회원_번호_인증이_꺼져_있으면_인증을_찾지_않고_기존처럼_변경을_허용한다() {
        var disabled = new PhoneChangeProof(new SignupPhonePolicy(false, false, "", ""), challenges, users);

        assertThat(disabled.consume(1L, "0212345678")).isFalse();
        verifyNoInteractions(challenges);
    }

    @Test
    void 인증할_수_없는_형식의_새_번호는_인증을_사용하지_않고_USER_024로_거절한다() {
        assertThatThrownBy(() -> proof.consume(1L, "0212345678"))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.UNSUPPORTED_MEMBER_PHONE);
        verifyNoInteractions(challenges);
    }

    @Test
    void 다른_회원이_쓰는_번호는_문자를_발급하기_전에_USER_003으로_거절한다() {
        when(users.existsByPhoneAndIdNot(NEW_PHONE, 1L)).thenReturn(true);

        assertThatThrownBy(() -> proof.issue(1L, NEW_PHONE))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.DUPLICATE_MEMBER_PHONE);
        verifyNoInteractions(challenges);
    }

    @Test
    void 발급과_확인과_사용은_같은_회원의_인증만_가리키고_다른_회원의_인증과는_겹치지_않는다() {
        UUID challengeId = UUID.randomUUID();
        var issued = ArgumentCaptor.forClass(byte[].class);
        var confirmed = ArgumentCaptor.forClass(byte[].class);
        var consumed = ArgumentCaptor.forClass(byte[].class);

        proof.issue(1L, NEW_PHONE);
        proof.confirm(1L, NEW_PHONE, challengeId);
        assertThat(proof.consume(1L, NEW_PHONE)).isTrue();
        proof.consume(2L, NEW_PHONE);

        verify(challenges).issue(any(), issued.capture(), eq(NEW_PHONE));
        verify(challenges).confirm(confirmed.capture(), eq(NEW_PHONE), eq(challengeId));
        verify(challenges, org.mockito.Mockito.times(2)).consume(consumed.capture(), eq(NEW_PHONE));
        byte[] mine = issued.getValue();
        assertThat(confirmed.getValue()).isEqualTo(mine);
        assertThat(consumed.getAllValues().get(0)).isEqualTo(mine);
        assertThat(consumed.getAllValues().get(1)).isNotEqualTo(mine);
    }
}
