package org.sopt.hashi.user.block.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {

    /**
     * 없으면 저장하고 이미 있으면 그대로 둔다(멱등). 존재 확인을 잠금 읽기(SELECT ... FOR UPDATE)로 하면
     * 없는 키에 갭 잠금이 걸려, 회원이 겹치지 않는 두 차단 요청도 같은 갭에 INSERT하며 교착될 수 있다.
     * 단일 INSERT는 삽입 의도 잠금만 잡아 서로 다른 관계끼리는 기다리지 않고, 같은 관계는 호출부의 users 행 잠금이 직렬화한다.
     * 스냅샷과 무관하게 최신 커밋 기준으로 유니크 키를 확인하므로 앞 요청이 커밋한 관계도 중복 저장하지 않는다.
     */
    @Modifying
    @Query(value = """
            insert into user_block (blocker_user_id, blocked_user_id, created_at, updated_at)
            values (:blockerUserId, :blockedUserId, current_timestamp(6), current_timestamp(6))
            on duplicate key update id = id
            """, nativeQuery = true)
    void insertIfAbsent(@Param("blockerUserId") Long blockerUserId, @Param("blockedUserId") Long blockedUserId);

    /**
     * 두 회원 행을 ID 오름차순으로 잠근다. A→B와 B→A 차단이 동시에 들어와도 FK 확인용 공유 잠금과
     * 엇갈리지 않게 같은 순서로 잠가 교착을 막는다. 탈퇴(soft delete) 여부와 무관하게 행을 잠근다.
     * 한 행씩 PK 동등 조건으로 잠가 실행 계획과 무관하게 해당 레코드만 잠근다(IN 목록은 작은 테이블에서 전체 스캔으로
     * 바뀌면 다른 회원 행과 갭까지 잠근다).
     */
    default void lockUsersInOrder(Long first, Long second) {
        lockUser(Math.min(first, second));
        lockUser(Math.max(first, second));
    }

    @Query(value = "select id from users where id = :userId for update", nativeQuery = true)
    List<Long> lockUser(@Param("userId") Long userId);

    /** 내가 차단한 회원(uk 선두 컬럼)과 나를 차단한 회원(보조 인덱스)을 각각 인덱스로 읽는다. */
    @Query("select b.blockedUserId from UserBlock b where b.blockerUserId = :userId")
    List<Long> findBlockedUserIds(@Param("userId") Long userId);

    @Query("select b.blockerUserId from UserBlock b where b.blockedUserId = :userId")
    List<Long> findBlockerUserIds(@Param("userId") Long userId);
}
