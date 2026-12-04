package org.sopt.hashi.notification.internal.reminder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.reservation.ReservationReminderInfo;
import org.sopt.hashi.review.ReviewPort;

class NotificationReminderSchedulerTest {

    private static final String RESTAURANT = "하시 스시";
    /** 한국 시각 12월 3일 오후 3시. */
    private static final Instant NOW = Instant.parse("2026-12-03T06:00:00Z");
    private static final LocalDateTime TOMORROW = LocalDateTime.of(2026, 12, 4, 0, 0);
    private static final LocalDateTime DAY_AFTER = LocalDateTime.of(2026, 12, 5, 0, 0);

    private final NotificationService notificationService = mock(NotificationService.class);
    private final ReservationPort reservationPort = mock(ReservationPort.class);
    private final ReviewPort reviewPort = mock(ReviewPort.class);
    private final MutableClock clock = new MutableClock(NOW);
    private final NotificationReminderScheduler scheduler =
            new NotificationReminderScheduler(notificationService, reservationPort, reviewPort, clock);

    @Test
    void 입금_기한이_3시간_안으로_들어온_입금_대기_예약에_기한_임박_안내를_보낸다() {
        Instant deadline = NOW.plus(Duration.ofHours(3));
        given(reservationPort.findAwaitingPaymentByDeadline(
                deadline.minus(NotificationReminderScheduler.PAYMENT_DEADLINE_LOOKBACK), deadline))
                .willReturn(List.of(reservation(12L, 7L, deadline)));
        given(notificationService.send(anyLong(), any())).willReturn(true);

        scheduler.sendPaymentDeadlineReminders();

        verify(notificationService).send(7L, NotificationContent.paymentDeadlineReminder(12L, RESTAURANT, deadline));
    }

    @Test
    void 다음_실행은_지난_실행이_찾은_기한_뒤부터_찾는다() {
        Instant firstUntil = NOW.plus(Duration.ofHours(3));
        scheduler.sendPaymentDeadlineReminders();
        clock.advance(Duration.ofMinutes(1));

        scheduler.sendPaymentDeadlineReminders();

        verify(reservationPort).findAwaitingPaymentByDeadline(firstUntil, firstUntil.plus(Duration.ofMinutes(1)));
    }

    @Test
    void 발송에_실패한_실행의_구간은_다음_실행이_다시_찾는다() {
        Instant scanned = NOW.plus(Duration.ofHours(3));
        scheduler.sendPaymentDeadlineReminders();
        clock.advance(Duration.ofMinutes(1));
        Instant failedUntil = scanned.plus(Duration.ofMinutes(1));
        given(reservationPort.findAwaitingPaymentByDeadline(scanned, failedUntil))
                .willReturn(List.of(reservation(12L, 7L, failedUntil), reservation(13L, 8L, failedUntil)));
        given(notificationService.send(anyLong(), any()))
                .willThrow(new IllegalStateException("db down"))
                .willReturn(true);

        assertThatCode(scheduler::sendPaymentDeadlineReminders).doesNotThrowAnyException();

        verify(notificationService).send(8L, NotificationContent.paymentDeadlineReminder(13L, RESTAURANT, failedUntil));
        clock.advance(Duration.ofMinutes(1));
        scheduler.sendPaymentDeadlineReminders();
        verify(reservationPort).findAwaitingPaymentByDeadline(scanned, scanned.plus(Duration.ofMinutes(2)));
    }

    @Test
    void 오래_멈췄다_다시_돌면_되짚는_범위까지만_찾는다() {
        scheduler.sendPaymentDeadlineReminders();
        clock.advance(Duration.ofHours(2));

        scheduler.sendPaymentDeadlineReminders();

        Instant until = NOW.plus(Duration.ofHours(5));
        verify(reservationPort).findAwaitingPaymentByDeadline(
                until.minus(NotificationReminderScheduler.PAYMENT_DEADLINE_LOOKBACK), until);
    }

    @Test
    void 대상_조회에_실패해도_예외를_올리지_않는다() {
        given(reservationPort.findAwaitingPaymentByDeadline(any(), any()))
                .willThrow(new IllegalStateException("db down"));

        assertThatCode(scheduler::sendPaymentDeadlineReminders).doesNotThrowAnyException();

        verifyNoInteractions(notificationService);
    }

    @Test
    void 한국_날짜로_내일_방문하는_확정_예약에_방문_전날_안내를_보낸다() {
        given(reservationPort.findConfirmedByVisit(
                LocalDateTime.of(2026, 12, 4, 0, 0), LocalDateTime.of(2026, 12, 5, 0, 0)))
                .willReturn(List.of(reservation(12L, 7L, null)));

        scheduler.sendVisitReminders();

        verify(notificationService).send(7L, NotificationContent.visitReminder(12L));
    }

    @Test
    void 방문_전날_안내_발송에_실패한_예약만_다시_보낸다() {
        given(reservationPort.findConfirmedByVisit(TOMORROW, DAY_AFTER))
                .willReturn(List.of(reservation(12L, 7L, null), reservation(13L, 8L, null)));
        given(notificationService.send(7L, NotificationContent.visitReminder(12L)))
                .willThrow(new IllegalStateException("db down"))
                .willReturn(true);
        scheduler.sendVisitReminders();
        clock.advance(Duration.ofMinutes(1));

        scheduler.retryVisitReminders();
        scheduler.retryVisitReminders();

        verify(notificationService, times(2)).send(7L, NotificationContent.visitReminder(12L));
        verify(notificationService, times(1)).send(8L, NotificationContent.visitReminder(13L));
        verify(reservationPort, times(2)).findConfirmedByVisit(TOMORROW, DAY_AFTER);
    }

    @Test
    void 방문_전날_안내_대상_조회에_실패하면_다시_찾아_전부_보낸다() {
        given(reservationPort.findConfirmedByVisit(TOMORROW, DAY_AFTER))
                .willThrow(new IllegalStateException("db down"))
                .willReturn(List.of(reservation(12L, 7L, null), reservation(13L, 8L, null)));
        scheduler.sendVisitReminders();
        clock.advance(Duration.ofMinutes(1));

        scheduler.retryVisitReminders();

        verify(notificationService).send(7L, NotificationContent.visitReminder(12L));
        verify(notificationService).send(8L, NotificationContent.visitReminder(13L));
    }

    @Test
    void 다시_보내기_전에_확정이_풀린_예약에는_방문_전날_안내를_보내지_않는다() {
        given(reservationPort.findConfirmedByVisit(TOMORROW, DAY_AFTER))
                .willReturn(List.of(reservation(12L, 7L, null)))
                .willReturn(List.of());
        given(notificationService.send(anyLong(), any())).willThrow(new IllegalStateException("db down"));
        scheduler.sendVisitReminders();
        clock.advance(Duration.ofMinutes(1));

        scheduler.retryVisitReminders();
        scheduler.retryVisitReminders();

        verify(notificationService, times(1)).send(7L, NotificationContent.visitReminder(12L));
        verify(reservationPort, times(2)).findConfirmedByVisit(TOMORROW, DAY_AFTER);
    }

    @Test
    void 날짜가_바뀌면_방문_전날_안내를_다시_보내지_않는다() {
        given(reservationPort.findConfirmedByVisit(TOMORROW, DAY_AFTER))
                .willReturn(List.of(reservation(12L, 7L, null)));
        given(notificationService.send(anyLong(), any())).willThrow(new IllegalStateException("db down"));
        scheduler.sendVisitReminders();
        clock.advance(Duration.ofHours(9));

        scheduler.retryVisitReminders();
        scheduler.retryVisitReminders();

        verify(notificationService, times(1)).send(7L, NotificationContent.visitReminder(12L));
        verify(reservationPort, times(1)).findConfirmedByVisit(any(), any());
    }

    @Test
    void 방문_전날_안내를_모두_보냈으면_다시_찾지_않는다() {
        given(reservationPort.findConfirmedByVisit(TOMORROW, DAY_AFTER))
                .willReturn(List.of(reservation(12L, 7L, null)));
        given(notificationService.send(anyLong(), any())).willReturn(true);
        scheduler.sendVisitReminders();

        scheduler.retryVisitReminders();

        verify(reservationPort, times(1)).findConfirmedByVisit(any(), any());
    }

    @Test
    void 지난_7일_안에_방문을_마쳤고_리뷰를_쓰지_않은_예약에만_리뷰_작성_안내를_보낸다() {
        given(reservationPort.findVisitedStandardByVisit(
                LocalDateTime.of(2026, 11, 26, 0, 0), LocalDateTime.of(2026, 12, 3, 0, 0)))
                .willReturn(List.of(reservation(12L, 7L, null), reservation(13L, 8L, null)));
        given(reviewPort.findReviewedReservationIds(List.of(12L, 13L))).willReturn(Set.of(13L));

        scheduler.sendReviewRequests();

        verify(notificationService).send(7L, NotificationContent.reviewRequested(12L));
        verify(notificationService, never()).send(8L, NotificationContent.reviewRequested(13L));
    }

    private static ReservationReminderInfo reservation(Long reservationId, Long userId, Instant paymentDeadline) {
        return new ReservationReminderInfo(reservationId, userId, RESTAURANT,
                LocalDateTime.of(2026, 12, 4, 19, 0), paymentDeadline);
    }

    private static final class MutableClock extends Clock {

        private Instant now;
        private final ZoneId zone;

        private MutableClock(Instant now) {
            this(now, ZoneId.of("Asia/Tokyo"));
        }

        private MutableClock(Instant now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
