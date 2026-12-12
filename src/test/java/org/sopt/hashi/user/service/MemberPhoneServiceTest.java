package org.sopt.hashi.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.MemberPhoneVerification;
import org.sopt.hashi.user.domain.MemberPhoneVerificationRepository;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class MemberPhoneServiceTest {
    private static final String STORED = "01011112222";
    private static final String NEW_PHONE = "01033334444";

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final UserRepository users = mock(UserRepository.class);
    private final MemberPhoneVerificationRepository verifications = mock(MemberPhoneVerificationRepository.class);
    private final PhoneChallengeService challenges = mock(PhoneChallengeService.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final SignupPhonePolicy policy =
            new SignupPhonePolicy(false, true, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "test");
    private final PhoneChangeProof changes = new PhoneChangeProof(policy, challenges, users);
    private final MemberPhoneService service =
            new MemberPhoneService(currentUser, users, verifications, policy, challenges, transactions, changes);

    @BeforeEach
    void signIn() {
        when(currentUser.currentUserId()).thenReturn(1L);
    }

    @Test
    void 번호를_보내지_않거나_저장된_번호를_보내면_저장된_번호의_인증을_발급한다() {
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(user(STORED)));
        var binding = new MemberPhoneVerification(STORED);
        ReflectionTestUtils.setField(binding, "id", 10L);
        when(verifications.findByPhone(STORED)).thenReturn(Optional.of(binding));
        var issued = new SignupPhoneChallengeResponse(UUID.randomUUID(), "1666-3538", "HASHI", 300);
        when(challenges.issue(any(), any(), eq(STORED))).thenReturn(issued);

        assertThat(service.issue(null)).isEqualTo(issued);
        assertThat(service.issue(STORED)).isEqualTo(issued);
        verify(users, never()).existsByPhoneAndIdNot(any(), any());
    }

    @Test
    void 저장된_번호와_다른_번호는_프로필과_인증_상태를_건드리지_않고_새_번호로_발급한다() {
        // 인증할 수 없는 예전 형식의 번호가 저장된 회원도 새 휴대폰 번호로는 바꿀 수 있어야 한다.
        User user = user("0212345678");
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(user));
        var issued = new SignupPhoneChallengeResponse(UUID.randomUUID(), "1666-3538", "HASHI", 300);
        when(challenges.issue(any(), any(), eq(NEW_PHONE))).thenReturn(issued);

        assertThat(service.issue(NEW_PHONE)).isEqualTo(issued);
        assertThat(user.getPhone()).isEqualTo("0212345678");
        verifyNoInteractions(verifications);
    }

    @Test
    void 저장된_번호_인증과_새_번호_인증은_발급_한도를_함께_쓰고_서로의_요청으로는_확인되지_않는다() {
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(user(STORED)));
        var binding = new MemberPhoneVerification(STORED);
        ReflectionTestUtils.setField(binding, "id", 10L);
        when(verifications.findByPhone(STORED)).thenReturn(Optional.of(binding));
        var limits = ArgumentCaptor.forClass(byte[].class);
        var contexts = ArgumentCaptor.forClass(byte[].class);

        service.issue(null);
        service.issue(NEW_PHONE);

        verify(challenges, times(2)).issue(limits.capture(), contexts.capture(), any());
        assertThat(limits.getAllValues().get(0)).isEqualTo(limits.getAllValues().get(1));
        assertThat(contexts.getAllValues().get(0)).isNotEqualTo(contexts.getAllValues().get(1));
    }

    @Test
    void 저장된_번호로_발급에_성공하면_앞서_받은_새_번호_인증을_버리고_발급이_실패하면_남겨_둔다() {
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(user(STORED)));
        var binding = new MemberPhoneVerification(STORED);
        ReflectionTestUtils.setField(binding, "id", 10L);
        when(verifications.findByPhone(STORED)).thenReturn(Optional.of(binding));
        var changeContext = ArgumentCaptor.forClass(byte[].class);
        var discarded = ArgumentCaptor.forClass(byte[].class);

        service.issue(NEW_PHONE);
        verify(challenges).issue(any(), changeContext.capture(), eq(NEW_PHONE));
        verify(challenges, never()).discard(any());

        when(challenges.issue(any(), any(), eq(STORED)))
                .thenThrow(new BusinessException(UserErrorCode.PHONE_PROOF_LIMIT))
                .thenReturn(new SignupPhoneChallengeResponse(UUID.randomUUID(), "1666-3538", "HASHI", 300));
        assertThatThrownBy(() -> service.issue(null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_LIMIT);
        verify(challenges, never()).discard(any());

        service.issue(STORED);
        verify(challenges).discard(discarded.capture());
        assertThat(discarded.getValue()).isEqualTo(changeContext.getValue());
    }

    @Test
    void 새_번호의_확인은_성공해도_저장_전에는_프로필_번호의_인증_상태를_바꾸지_않는다() {
        UUID challengeId = UUID.randomUUID();
        when(users.findActivePhone(1L)).thenReturn(Optional.of(STORED));
        when(challenges.confirm(any(), eq(NEW_PHONE), eq(challengeId))).thenReturn(true);

        assertThat(service.confirm(challengeId, NEW_PHONE)).isTrue();
        verifyNoInteractions(verifications, transactions);
    }

    private User user(String phone) {
        User user = User.onboard("하시", "HASHI", LocalDate.of(1998, 1, 1), phone, "hashi@example.com", null);
        ReflectionTestUtils.setField(user, "id", 1L);
        return user;
    }
}
