package org.sopt.hashi.user.block.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {

    /**
     * 잠금 읽기라 트랜잭션 스냅샷과 무관하게 마지막으로 커밋된 관계를 본다.
     * 같은 요청이 앞 트랜잭션의 커밋을 기다린 뒤에도 그 행을 확인해 중복 저장하지 않는다.
     */
    @Query(value = """
            select id from user_block
            where blocker_user_id = :blockerUserId and blocked_user_id = :blockedUserId
            for update
            """, nativeQuery = true)
    List<Long> findIdsForUpdate(@Param("blockerUserId") Long blockerUserId,
                                @Param("blockedUserId") Long blockedUserId);

    default boolean existsForUpdate(Long blockerUserId, Long blockedUserId) {
        return !findIdsForUpdate(blockerUserId, blockedUserId).isEmpty();
    }

    /**
     * 두 회원 행을 ID 오름차순으로 잠근다. A→B와 B→A 차단이 동시에 들어와도 FK 확인용 공유 잠금과
     * 엇갈리지 않게 같은 순서로 잠가 교착을 막는다. 탈퇴(soft delete) 여부와 무관하게 행을 잠근다.
     */
    @Query(value = "select id from users where id in (:first, :second) order by id for update", nativeQuery = true)
    List<Long> lockUsersInOrder(@Param("first") Long first, @Param("second") Long second);

    /** 내가 차단한 회원(uk 선두 컬럼)과 나를 차단한 회원(보조 인덱스)을 각각 인덱스로 읽는다. */
    @Query("select b.blockedUserId from UserBlock b where b.blockerUserId = :userId")
    List<Long> findBlockedUserIds(@Param("userId") Long userId);

    @Query("select b.blockerUserId from UserBlock b where b.blockedUserId = :userId")
    List<Long> findBlockerUserIds(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from UserBlock b where b.blockerUserId = :userId")
    int deleteByBlockerUserId(@Param("userId") Long userId);
}
