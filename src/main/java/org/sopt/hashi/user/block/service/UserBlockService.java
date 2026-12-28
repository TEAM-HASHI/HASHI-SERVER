package org.sopt.hashi.user.block.service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import org.sopt.hashi.user.block.domain.UserBlock;
import org.sopt.hashi.user.block.domain.UserBlockRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 차단. 두 회원의 users 행을 ID 오름차순으로 잠가 같은 요청, 맞차단, 탈퇴와 직렬화한다.
 * 회원 활성 확인은 잠금 읽기, 관계 저장은 유니크 키 기준 단일 INSERT(없을 때만)라 호출 트랜잭션의 스냅샷과
 * 무관하게 최신 커밋을 본다. 이미 있는 관계는 그대로 성공으로 본다(멱등).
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
        userBlockRepository.lockUsersInOrder(
                Math.min(blockerUserId, blockedUserId), Math.max(blockerUserId, blockedUserId));
        if (userRepository.findByIdForUpdate(blockerUserId).isEmpty()) {
            return false;
        }
        UserBlock relation = UserBlock.of(blockerUserId, blockedUserId);
        // JPA Auditing(BaseTimeEntity)과 같은 시계를 쓴다. DATETIME(6) 정밀도에 맞춰 자른다
        userBlockRepository.insertIfAbsent(relation.getBlockerUserId(), relation.getBlockedUserId(),
                LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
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
