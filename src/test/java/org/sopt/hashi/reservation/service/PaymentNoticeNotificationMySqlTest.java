package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.domain.NotificationRepository;
import org.sopt.hashi.notification.domain.NotificationType;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.UserPort;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 모듈의 입금 안내 저장이 실제 예약 포트로 입금 기한을 확정하는지 실제 MySQL에서 확인한다(#363).
 * 예약 쪽 포트 구현이 패키지 전용이라 이 패키지에 둔다.
 */
@DataJpaTest
@Import({ReservationService.class, DepositAccountConfig.class, ReservationPortImpl.class, NotificationService.class, TimeConfig.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class PaymentNoticeNotificationMySqlTest {

    private static final long USER_ID = 1L;

    @Autowired ReservationRepository reservations;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationService notificationService;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean PointPort points;
    @MockitoBean UserPort users;
    @MockitoBean RestaurantPort restaurants;
    @MockitoBean CurrentUserProvider currentUser;
    @MockitoBean CurrentActorProvider actor;
    @MockitoBean MediaPort media;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM notification");
        given(users.lockActiveUser(anyLong())).willReturn(true);
    }

    @Test
    void 입금_안내를_저장하면_저장_시각부터_24시간으로_기한을_확정하고_다시_보내도_그_기한을_유지한다() {
        // 10분 전에 입금 대기로 바뀐 예약 — 임시 기한은 전환 시각 + 24시간이다
        Instant waitStart = Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);
        Long id = awaitingPayment(waitStart);
        Instant provisional = waitStart.plus(Reservation.PAYMENT_WINDOW);
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        assertThat(notificationService.sendPaymentRequested(USER_ID, id, "식당")).isTrue();

        Reservation saved = reservations.findById(id).orElseThrow();
        assertThat(saved.paymentNoticeRecorded()).isTrue();
        assertThat(saved.getPaymentDeadline())
                .isAfter(provisional)
                .isBetween(before.plus(Reservation.PAYMENT_WINDOW), Instant.now().plus(Reservation.PAYMENT_WINDOW));
        assertThat(notifications.findByUserIdAndDedupKey(USER_ID, NotificationContent.paymentRequestedKey(id)))
                .get()
                .extracting(Notification::getBody)
                .isEqualTo(NotificationContent.paymentRequested(id, "식당", saved.getPaymentDeadline()).body());

        // 같은 안내를 다시 보내도 처음 확정한 기한과 알림 한 건을 유지한다
        assertThat(notificationService.sendPaymentRequested(USER_ID, id, "식당")).isFalse();
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(saved.getPaymentDeadline());
        assertThat(paymentNotices(id)).hasSize(1);
    }

    @Test
    void 입금_대기를_벗어나_취소된_예약은_입금_안내를_만들지_않고_기한도_바꾸지_않는다() {
        Long canceled = awaitingPayment(Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS));
        Reservation booking = reservations.findById(canceled).orElseThrow();
        Instant provisional = booking.getPaymentDeadline();
        booking.changeStatusByAdmin(ReservationStatus.CANCELED, Instant.now());
        reservations.saveAndFlush(booking);

        assertThat(notificationService.sendPaymentRequested(USER_ID, canceled, "식당")).isFalse();

        assertThat(reservations.findById(canceled).orElseThrow().getPaymentDeadline()).isEqualTo(provisional);
        assertThat(paymentNotices(canceled)).isEmpty();
    }

    private List<String> paymentNotices(Long reservationId) {
        return jdbc.queryForList("SELECT body FROM notification WHERE type = ? AND target_id = ?", String.class,
                NotificationType.PAYMENT_REQUESTED.name(), reservationId);
    }

    private Long awaitingPayment(Instant waitStart) {
        Reservation booking = Reservation.anywhere(USER_ID, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, waitStart);
        return reservations.saveAndFlush(booking).getId();
    }
}
