package org.sopt.hashi.user.block.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.sopt.hashi.BaseTimeEntity;

/**
 * 회원 차단 관계. 차단은 양방향 노출 제한에 쓰이며 해제 기능은 없다.
 * 탈퇴해도 행을 지우지 않는다(회원은 soft delete). 지우면 익명화된 탈퇴 회원 리뷰가 차단 상대에게 다시 보여 사실상 해제가 된다.
 */
@Getter
@Entity
@Table(name = "user_block", uniqueConstraints = @UniqueConstraint(
        name = "uk_user_block_blocker_blocked", columnNames = {"blocker_user_id", "blocked_user_id"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserBlock extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "blocker_user_id", nullable = false)
    private Long blockerUserId;

    @Column(name = "blocked_user_id", nullable = false)
    private Long blockedUserId;

    private UserBlock(Long blockerUserId, Long blockedUserId) {
        this.blockerUserId = Objects.requireNonNull(blockerUserId);
        this.blockedUserId = Objects.requireNonNull(blockedUserId);
        if (blockerUserId.equals(blockedUserId)) {
            throw new IllegalArgumentException("a member cannot block themselves");
        }
    }

    public static UserBlock of(Long blockerUserId, Long blockedUserId) {
        return new UserBlock(blockerUserId, blockedUserId);
    }
}
