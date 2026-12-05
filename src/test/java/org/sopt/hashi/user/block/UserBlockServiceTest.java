package org.sopt.hashi.user.block;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.user.block.domain.UserBlock;
import org.sopt.hashi.user.block.domain.UserBlockRepository;
import org.sopt.hashi.user.block.service.UserBlockService;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;

@ExtendWith(MockitoExtension.class)
class UserBlockServiceTest {

    @Mock private UserBlockRepository userBlockRepository;
    @Mock private UserRepository userRepository;

    private UserBlockService service;

    @BeforeEach
    void setUp() {
        service = new UserBlockService(userBlockRepository, userRepository);
    }

    @Test
    void 차단한_회원의_행을_잠근_뒤_관계를_저장한다() {
        given(userRepository.findByIdForUpdate(1L)).willReturn(Optional.of(mock(User.class)));

        assertThat(service.block(1L, 2L)).isTrue();

        ArgumentCaptor<UserBlock> saved = ArgumentCaptor.forClass(UserBlock.class);
        verify(userBlockRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getBlockerUserId()).isEqualTo(1L);
        assertThat(saved.getValue().getBlockedUserId()).isEqualTo(2L);
    }

    @Test
    void 맞차단_교착을_막기_위해_두_회원을_ID_오름차순으로_잠근다() {
        given(userRepository.findByIdForUpdate(9L)).willReturn(Optional.of(mock(User.class)));

        service.block(9L, 4L);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(userBlockRepository, userRepository);
        order.verify(userBlockRepository).lockUsersInOrder(4L, 9L);
        order.verify(userRepository).findByIdForUpdate(9L);
        order.verify(userBlockRepository).existsForUpdate(9L, 4L);
    }

    @Test
    void 이미_차단한_관계는_새로_만들지_않고_성공으로_본다() {
        given(userRepository.findByIdForUpdate(1L)).willReturn(Optional.of(mock(User.class)));
        given(userBlockRepository.existsForUpdate(1L, 2L)).willReturn(true);

        assertThat(service.block(1L, 2L)).isTrue();

        verify(userBlockRepository, never()).saveAndFlush(any());
    }

    @Test
    void 탈퇴한_회원은_차단할_수_없다() {
        given(userRepository.findByIdForUpdate(1L)).willReturn(Optional.empty());

        assertThat(service.block(1L, 2L)).isFalse();

        verify(userBlockRepository).lockUsersInOrder(1L, 2L);
        verify(userBlockRepository, never()).saveAndFlush(any());
    }

    @Test
    void 본인은_차단할_수_없다() {
        assertThatThrownBy(() -> service.block(1L, 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserBlock.of(1L, 1L)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(userRepository, userBlockRepository);
    }

    @Test
    void 차단_관계는_양방향을_합쳐_돌려준다() {
        given(userBlockRepository.findBlockedUserIds(1L)).willReturn(List.of(2L, 3L));
        given(userBlockRepository.findBlockerUserIds(1L)).willReturn(List.of(3L, 4L));

        assertThat(service.findBlockRelatedUserIds(1L)).containsExactlyInAnyOrder(2L, 3L, 4L);
        assertThat(service.findBlockRelatedUserIds(null)).isEmpty();
    }
}
