package org.sopt.hashi.reservation.service;

import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 입금 안내 성공 시각으로 입금 기한을 정한다(후불 결제 정책: 결제 안내 시각부터 24시간).
 *
 * <p>알림 모듈이 입금 안내 알림을 저장하는 트랜잭션에 참여한다. 어드민 상태 변경과 같은 예약 행 잠금으로 줄을 세워,
 * 확정·취소와 동시에 와도 이미 끝난 예약에 기한을 만들지 않는다.
 */
@Slf4j
@Service
class ReservationPaymentNoticeService {

    private final ReservationRepository reservationRepository;

    ReservationPaymentNoticeService(ReservationRepository reservationRepository) {
        this.reservationRepository = reservationRepository;
    }

    @Transactional
    public Optional<Instant> record(Long reservationId, Instant noticedAt) {
        Reservation reservation = reservationRepository.findForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ReservationErrorCode.NOT_FOUND));
        boolean firstNotice = reservation.getPaymentDeadline() == null;
        Optional<Instant> deadline = reservation.recordPaymentNotice(noticedAt);
        if (deadline.isEmpty()) {
            log.info("입금 대기가 아니라 입금 기한을 정하지 않음. reservationId={}, status={}, paymentStatus={}",
                    reservationId, reservation.getReservationStatus(), reservation.getPaymentStatus());
        } else if (firstNotice) {
            log.info("입금 안내 성공으로 입금 기한 확정. reservationId={}, deadline={}", reservationId, deadline.get());
        }
        return deadline;
    }
}
