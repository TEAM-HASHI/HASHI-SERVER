package org.sopt.hashi.auth.internal.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.account.AuthAccountService;
import org.sopt.hashi.auth.internal.account.AuthProvider;

class StoreReviewProvisionerTest {
    private final AuthAccountService identities = mock(AuthAccountService.class);
    private final StoreReviewAccount members = mock(StoreReviewAccount.class);
    private final StoreReviewProvisioner subject = new StoreReviewProvisioner(identities, members);

    @Test
    void 새_회원은_심사_제공자에만_연결한다() {
        when(members.prepare(null)).thenReturn(42L);
        assertThat(subject.prepare(true)).isEqualTo(42L);
        verify(identities).link(AuthProvider.STORE_REVIEW, "primary", 42L);
    }

    @Test
    void 가입_충돌_후에는_기존_연결이_없으면_거부한다() {
        assertThatThrownBy(() -> subject.prepare(false))
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.APP_AUTH_UNAVAILABLE);
        verifyNoInteractions(members);
    }

    @Test
    void 기존_심사_회원이_비활성이면_새_회원으로_대체하지_않는다() {
        when(identities.findUserId(AuthProvider.STORE_REVIEW, "primary")).thenReturn(Optional.of(42L));
        when(members.prepare(42L)).thenReturn(0L);
        assertThatThrownBy(() -> subject.prepare(true))
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.APP_AUTH_UNAVAILABLE);
    }

    @Test
    void 이미_연결된_회원과_다른_번호로_로그인할_수_없다() {
        when(identities.findUserId(AuthProvider.STORE_REVIEW, "primary")).thenReturn(Optional.of(42L));
        when(members.prepare(42L)).thenReturn(43L);
        assertThatThrownBy(() -> subject.prepare(true))
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.APP_AUTH_UNAVAILABLE);
    }

    @Test
    void 웹에서_정확히_표현할_수_없는_번호는_거부한다() {
        when(members.prepare(null)).thenReturn(-1L, 0L, 9_007_199_254_740_992L);
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> subject.prepare(true))
                    .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.APP_AUTH_UNAVAILABLE);
        }
    }
}
