package org.sopt.hashi.notification.internal.reminder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.reservation.ReservationReminderInfo;
import org.sopt.hashi.review.ReviewPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 정해진 시각에 보내는 소식 알림 — 입금 기한 3시간 전, 방문 전날, 방문 다음 날 리뷰 작성 안내
 * (NOTIFICATION_NEWS §4의 9·13·17번).
 *
 * <p>발송을 예약해 두지 않고 실행할 때마다 조건에 맞는 예약을 찾는다. 예약이 취소되거나 바뀌어 조건에서 벗어나면
 * 찾지 못하므로 보내지 않는다(§5.4.4). 같은 예약을 다시 찾아도 알림은 사건 키로 한 번만 만들어진다.
 *
 * <p>방문 일시는 식당 현지(일본) 시각이고 발송 기준은 한국 날짜다. 두 지역의 시차가 없어 한국 날짜를 방문 날짜와
 * 그대로 비교한다.
 */
@Slf4j
@Component
public class NotificationReminderScheduler {

    static final Duration PAYMENT_DEADLINE_LEAD = Duration.ofHours(3);
    /** 입금 기한 안내를 놓쳤을 때 되짚는 범위 — 재시작이나 실패로 건너뛴 구간을 이만큼까지 다시 찾는다. */
    static final Duration PAYMENT_DEADLINE_LOOKBACK = Duration.ofMinutes(30);
    /** 리뷰 작성 안내를 되짚는 방문일 범위 — 어드민이 방문 완료를 며칠 늦게 처리해도 안내가 나가게 한다. */
    static final int REVIEW_REQUEST_LOOKBACK_DAYS = 7;

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final long PAYMENT_DEADLINE_INTERVAL_MILLIS = 60_000L;
    private static final long VISIT_RETRY_INTERVAL_MILLIS = 60_000L;

    private final NotificationService notificationService;
    private final ReservationPort reservationPort;
    private final ReviewPort reviewPort;
    private final Clock clock;

    /** 입금 기한 안내를 이 기한까지 찾아 보냈다. 재시작하면 비어 되짚는 범위부터 다시 찾는다. */
    private Instant paymentDeadlineScannedUntil;

    /** 오늘 보내지 못해 다시 보낼 방문 전날 안내. 없으면 null이고, 재시작하면 비어 그날 남은 안내는 나가지 않는다. */
    private VisitRetry visitRetry;

    public NotificationReminderScheduler(NotificationService notificationService,
                                         ReservationPort reservationPort,
                                         ReviewPort reviewPort,
                                         @Qualifier("japanClock") Clock clock) {
        this.notificationService = notificationService;
        this.reservationPort = reservationPort;
        this.reviewPort = reviewPort;
        this.clock = clock;
    }

    /**
     * 입금 기한이 3시간 안으로 들어온 입금 대기 예약에 기한 임박 안내를 보낸다. 지난 실행이 찾은 기한 뒤부터 찾아
     * 예약 하나를 한 번만 다루고, 실패한 실행의 구간은 다음 실행이 다시 찾는다.
     */
    @Scheduled(fixedDelay = PAYMENT_DEADLINE_INTERVAL_MILLIS, initialDelay = PAYMENT_DEADLINE_INTERVAL_MILLIS)
    public void sendPaymentDeadlineReminders() {
        Instant until = clock.instant().plus(PAYMENT_DEADLINE_LEAD);
        Instant earliest = until.minus(PAYMENT_DEADLINE_LOOKBACK);
        Instant after = paymentDeadlineScannedUntil == null || paymentDeadlineScannedUntil.isBefore(earliest)
                ? earliest : paymentDeadlineScannedUntil;
        Outcome outcome = run("입금 기한 임박", () -> reservationPort.findAwaitingPaymentByDeadline(after, until),
                reservation -> NotificationContent.paymentDeadlineReminder(reservation.reservationId(),
                        reservation.restaurantName(), reservation.paymentDeadline()));
        if (outcome.complete()) {
            paymentDeadlineScannedUntil = until;
        }
    }

    /** 내일 방문하는 확정 예약에 방문 전날 안내를 보낸다. 조회나 발송에 실패한 몫은 {@link #retryVisitReminders()}가 잇는다. */
    @Scheduled(cron = "0 0 15 * * *", zone = "Asia/Seoul")
    public synchronized void sendVisitReminders() {
        sendVisitReminders(LocalDate.now(clock.withZone(KOREA)), null);
    }

    /**
     * 오늘 15:00 실행에서 보내지 못한 방문 전날 안내를 다시 보낸다. 그 사이 취소된 예약에 보내지 않도록 대상을 다시 찾고,
     * 발송에 실패했던 예약만 고른다(조회부터 실패했으면 전부). 날짜가 바뀌면 전날 안내가 아니므로 그만둔다.
     */
    @Scheduled(fixedDelay = VISIT_RETRY_INTERVAL_MILLIS, initialDelay = VISIT_RETRY_INTERVAL_MILLIS)
    public synchronized void retryVisitReminders() {
        VisitRetry retry = visitRetry;
        if (retry == null) {
            return;
        }
        if (!retry.day().equals(LocalDate.now(clock.withZone(KOREA)))) {
            log.error("방문 전날 안내를 끝내 보내지 못했다. day={}, reservationIds={}", retry.day(), retry.reservationIds());
            visitRetry = null;
            return;
        }
        sendVisitReminders(retry.day(), retry.reservationIds());
    }

    /** @param only 이 예약만 보낸다. null이면 찾은 예약 전부 */
    private void sendVisitReminders(LocalDate today, Set<Long> only) {
        Outcome outcome = run("방문 전날", () -> reservationPort.findConfirmedByVisit(
                                today.plusDays(1).atStartOfDay(), today.plusDays(2).atStartOfDay()).stream()
                        .filter(reservation -> only == null || only.contains(reservation.reservationId()))
                        .toList(),
                reservation -> NotificationContent.visitReminder(reservation.reservationId()));
        if (outcome.complete()) {
            visitRetry = null;
        } else {
            visitRetry = new VisitRetry(today, outcome.queryFailed() ? only : outcome.failedReservationIds());
        }
    }

    /** 어제까지 방문을 마쳤고 아직 리뷰를 쓰지 않은 등록 식당 예약에 리뷰 작성 안내를 보낸다. */
    @Scheduled(cron = "0 0 15 * * *", zone = "Asia/Seoul")
    public void sendReviewRequests() {
        LocalDate today = LocalDate.now(clock.withZone(KOREA));
        run("리뷰 작성", () -> {
            List<ReservationReminderInfo> visited = reservationPort.findVisitedStandardByVisit(
                    today.minusDays(REVIEW_REQUEST_LOOKBACK_DAYS).atStartOfDay(), today.atStartOfDay());
            Set<Long> reviewed = reviewPort.findReviewedReservationIds(
                    visited.stream().map(ReservationReminderInfo::reservationId).toList());
            return visited.stream()
                    .filter(reservation -> !reviewed.contains(reservation.reservationId()))
                    .toList();
        }, reservation -> NotificationContent.reviewRequested(reservation.reservationId()));
    }

    /**
     * 대상 예약을 찾아 하나씩 보낸다. 한 건이 실패해도 나머지는 보내고, 스케줄러 스레드로 예외를 올리지 않는다.
     *
     */
    private Outcome run(String name, Supplier<List<ReservationReminderInfo>> targets,
                        Function<ReservationReminderInfo, NotificationContent> content) {
        List<ReservationReminderInfo> reservations;
        try {
            reservations = targets.get();
        } catch (RuntimeException e) {
            log.error("{} 안내 대상 조회 실패 — 다음 실행에서 다시 시도한다.", name, e);
            return new Outcome(true, Set.of());
        }
        int sent = 0;
        Set<Long> failed = new LinkedHashSet<>();
        for (ReservationReminderInfo reservation : reservations) {
            try {
                if (notificationService.send(reservation.userId(), content.apply(reservation))) {
                    sent++;
                }
            } catch (RuntimeException e) {
                failed.add(reservation.reservationId());
                log.error("{} 안내 발송 실패. reservationId={}", name, reservation.reservationId(), e);
            }
        }
        if (sent > 0 || !failed.isEmpty()) {
            log.info("{} 안내 발송. targets={}, sent={}, failed={}", name, reservations.size(), sent, failed.size());
        }
        return new Outcome(false, failed);
    }

    /** 한 번 실행한 결과 — 대상 조회가 실패했는지와 발송에 실패한 예약. */
    private record Outcome(boolean queryFailed, Set<Long> failedReservationIds) {

        boolean complete() {
            return !queryFailed && failedReservationIds.isEmpty();
        }
    }

    /** 다시 보낼 방문 전날 안내 — 처음 실행한 한국 날짜와 대상 예약(null이면 그날 대상 전부). */
    private record VisitRetry(LocalDate day, Set<Long> reservationIds) {
    }
}
