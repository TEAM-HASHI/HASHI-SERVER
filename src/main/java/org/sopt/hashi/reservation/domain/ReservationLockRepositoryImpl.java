package org.sopt.hashi.reservation.domain;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public class ReservationLockRepositoryImpl implements ReservationLockRepository {

    private final EntityManager entityManager;

    public ReservationLockRepositoryImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public Optional<Reservation> findForUpdateRefreshed(Long id) {
        Reservation reservation = entityManager.find(Reservation.class, id);
        if (reservation == null) {
            return Optional.empty();
        }
        // 잠금 읽기로 다시 읽어야 REPEATABLE READ에서도 스냅샷이 아닌 커밋된 최신 행을 본다
        entityManager.refresh(reservation, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(reservation);
    }
}
