package org.sopt.hashi.auth.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.token.RefreshTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 탈퇴 계정 정리는 계정 연결 삭제·리프레시 폐기·블랙리스트 등록을 모두 수행해야 하고,
 * 탈퇴 트랜잭션이 롤백되면 블랙리스트만 되돌려 회원이 14일간 묶이는 일을 막아야 한다.
 */
class AuthAccountPortImplTest {

    private final AuthAccountService authAccountService = mock(AuthAccountService.class);
    private final RefreshTokenStore refreshTokenStore = mock(RefreshTokenStore.class);
    private final TokenBlacklist tokenBlacklist = mock(TokenBlacklist.class);
    private final org.sopt.hashi.auth.internal.token.SessionTokenStore sessions =
            mock(org.sopt.hashi.auth.internal.token.SessionTokenStore.class);
    private final AuthAccountPortImpl port = new AuthAccountPortImpl(
            authAccountService, refreshTokenStore, tokenBlacklist, sessions);

    @BeforeEach
    void setUp() {
        // 프록시 없는 단위 테스트라 탈퇴 트랜잭션의 동기화 컨텍스트를 직접 연다
        TransactionSynchronizationManager.initSynchronization();
        given(tokenBlacklist.blockUser(7L)).willReturn("withdrawn:mine");
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void 세션_폐기_실패로_롤백돼도_블랙리스트를_복구한다() {
        org.mockito.Mockito.doThrow(new IllegalStateException("redis unavailable")).when(sessions).revokeAll(7L);
        assertThatThrownBy(() -> port.unlinkWithdrawnAccount(7L)).isInstanceOf(IllegalStateException.class);
        var callbacks = TransactionSynchronizationManager.getSynchronizations();
        assertThat(callbacks).hasSize(1);
        callbacks.getFirst().afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(tokenBlacklist).unblockUser(7L, "withdrawn:mine");
    }

    @Test
    @DisplayName("계정 연결 삭제 → 리프레시 폐기 → 블랙리스트 등록 순으로 정리한다")
    void 탈퇴_계정_정리() {
        port.unlinkWithdrawnAccount(7L);

        InOrder order = inOrder(authAccountService, refreshTokenStore, tokenBlacklist);
        order.verify(authAccountService).unlink(7L);
        order.verify(refreshTokenStore).revoke(AuthRoles.USER, 7L);
        order.verify(tokenBlacklist).blockUser(7L);
        verify(sessions).revokeAll(7L);
    }

    @Test
    void 탈퇴가_커밋되면_차단을_유지하고_이전_대기만_해제한다() {
        port.unlinkWithdrawnAccount(7L);
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        assertThat(synchronizations).hasSize(1);

        synchronizations.getFirst().afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        verify(tokenBlacklist).confirmWithdrawal(7L, "withdrawn:mine");
        verify(tokenBlacklist, never()).unblockUser(7L, "withdrawn:mine");
    }

    @Test
    void 결과가_불명확한_탈퇴는_정리하지_않는다() {
        port.unlinkWithdrawnAccount(7L);
        TransactionSynchronizationManager.getSynchronizations().getFirst()
                .afterCompletion(TransactionSynchronization.STATUS_UNKNOWN);
        verify(tokenBlacklist, never()).confirmWithdrawal(7L, "withdrawn:mine");
        verify(tokenBlacklist, never()).unblockUser(7L, "withdrawn:mine");
    }

    @Test
    void 롤백된_탈퇴는_내_표식만_복구하고_커밋_처리하지_않는다() {
        port.unlinkWithdrawnAccount(7L);
        TransactionSynchronizationManager.getSynchronizations().getFirst()
                .afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(tokenBlacklist).unblockUser(7L, "withdrawn:mine");
        verify(tokenBlacklist, never()).confirmWithdrawal(7L, "withdrawn:mine");
    }
}
