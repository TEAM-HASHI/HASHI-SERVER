package org.sopt.hashi.user.block.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {

    boolean existsByBlockerUserIdAndBlockedUserId(Long blockerUserId, Long blockedUserId);

    /** 내가 차단한 회원(uk 선두 컬럼)과 나를 차단한 회원(보조 인덱스)을 각각 인덱스로 읽는다. */
    @Query("select b.blockedUserId from UserBlock b where b.blockerUserId = :userId")
    List<Long> findBlockedUserIds(@Param("userId") Long userId);

    @Query("select b.blockerUserId from UserBlock b where b.blockedUserId = :userId")
    List<Long> findBlockerUserIds(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from UserBlock b where b.blockerUserId = :userId")
    int deleteByBlockerUserId(@Param("userId") Long userId);
}
