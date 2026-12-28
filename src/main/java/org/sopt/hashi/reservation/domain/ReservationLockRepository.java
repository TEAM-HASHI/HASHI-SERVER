package org.sopt.hashi.reservation.domain;

import java.util.Optional;

/** 예약 행을 잠그면서 커밋된 최신 값으로 다시 읽는 조회. */
public interface ReservationLockRepository {

    /**
     * 예약 행을 잠그고, 같은 트랜잭션에서 이미 읽어 둔 엔티티가 있어도 잠근 행의 최신 값으로 다시 채워 돌려준다.
     *
     * <p>{@code findForUpdate}는 영속성 컨텍스트에 이미 있는 엔티티를 DB 값으로 갱신하지 않는다. 그러면 다른 트랜잭션이
     * 그 사이 커밋한 변경을 보지 못하고 덮어쓸 수 있다. 다시 읽을 때 이 엔티티의 아직 반영하지 않은 변경은 버려진다.
     */
    Optional<Reservation> findForUpdateRefreshed(Long id);
}
