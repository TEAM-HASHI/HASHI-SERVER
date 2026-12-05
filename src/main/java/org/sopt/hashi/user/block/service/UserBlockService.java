package org.sopt.hashi.user.block.service;

import java.util.HashSet;
import java.util.Set;
import org.sopt.hashi.user.block.domain.UserBlock;
import org.sopt.hashi.user.block.domain.UserBlockRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 차단. 차단한 회원의 users 행을 잠가 같은 회원의 동시 요청과 탈퇴 정리를 직렬화하고,
 * 이미 있는 관계는 그대로 성공으로 본다(멱등).
 */
@Service
public class UserBlockService {

    private final UserBlockRepository userBlockRepository;
    private final UserRepository userRepository;

    public UserBlockService(UserBlockRepository userBlockRepository, UserRepository userRepository) {
        this.userBlockRepository = userBlockRepository;
        this.userRepository = userRepository;
    }

    /** 활성 회원이 아니면 false. 이미 차단한 관계면 새로 만들지 않고 true를 돌려준다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean block(Long blockerUserId, Long blockedUserId) {
        if (blockerUserId.equals(blockedUserId)) {
            throw new IllegalArgumentException("a member cannot block themselves");
        }
        if (userRepository.findByIdForUpdate(blockerUserId).isEmpty()) {
            return false;
        }
        if (!userBlockRepository.existsByBlockerUserIdAndBlockedUserId(blockerUserId, blockedUserId)) {
            userBlockRepository.saveAndFlush(UserBlock.of(blockerUserId, blockedUserId));
        }
        return true;
    }

    /** 조회자가 차단했거나 조회자를 차단한 회원. 양방향 노출 제한에 사용한다. */
    @Transactional(readOnly = true)
    public Set<Long> findBlockRelatedUserIds(Long userId) {
        if (userId == null) {
            return Set.of();
        }
        Set<Long> related = new HashSet<>(userBlockRepository.findBlockedUserIds(userId));
        related.addAll(userBlockRepository.findBlockerUserIds(userId));
        return Set.copyOf(related);
    }
}
