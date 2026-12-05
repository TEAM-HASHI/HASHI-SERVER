package org.sopt.hashi.reservation.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 입금 안내 성공 시각으로 입금 기한을 정한다(후불 결제 정책: 결제 안내 시각부터 24시간).
 *
 * <p>알림 모듈이 입금 안내 알림을 저장하는 트랜잭션에 반드시 참여한다(MANDATORY) — 따로 커밋되면 안내 저장이 실패해도
 * 기한이 남는다. 어드민 상태 변경과 같은 예약 행 잠금으로 줄을 세워, 확정·취소와 동시에 와도 이미 끝난 예약에
 * 기한을 만들지 않는다. 예약이 없을 때도 예외 대신 empty를 돌려준다 — 예외는 호출자 트랜잭션 전체를 롤백 전용으로
 * 만들기 때문이다.
 */
@Slf4j
@Service
class ReservationPaymentNoticeService {

    private final ReservationRepository reservationRepository;
    private final Clock clock;

    ReservationPaymentNoticeService(ReservationRepository reservationRepository,
                                    @Qualifier("japanClock") Clock clock) {
        this.reservationRepository = reservationRepository;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> record(Long reservationId) {
        Optional<Reservation> found = reservationRepository.findForUpdate(reservationId);
        if (found.isEmpty()) {
            log.warn("입금 안내 대상 예약이 없음. reservationId={}", reservationId);
            return Optional.empty();
        }
        Reservation reservation = found.get();
        boolean firstNotice = reservation.getPaymentDeadline() == null;
        Optional<Instant> deadline = reservation.recordPaymentNotice(clock.instant());
        if (deadline.isEmpty()) {
            log.info("입금 대기가 아니라 입금 기한을 정하지 않음. reservationId={}, status={}, paymentStatus={}",
                    reservationId, reservation.getReservationStatus(), reservation.getPaymentStatus());
        } else if (firstNotice) {
            log.info("입금 안내 성공으로 입금 기한 확정. reservationId={}, deadline={}", reservationId, deadline.get());
        }
        return deadline;
    }
}
