package org.sopt.hashi.notification.internal.retention;

import java.time.Clock;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 보관 기간이 지난 소식 알림 삭제. 소식 알림은 생성 시점부터 2년간 보관하고 그 뒤에는 자동으로 지운다
 * (NOTIFICATION_NEWS §5.1). 사용자가 직접 지우는 기능은 없다.
 */
@Slf4j
@Component
public class NotificationRetentionScheduler {

    static final int RETENTION_YEARS = 2;

    private final NotificationService notificationService;
    private final Clock clock;

    public NotificationRetentionScheduler(NotificationService notificationService,
                                          @Qualifier("japanClock") Clock clock) {
        this.notificationService = notificationService;
        this.clock = clock;
    }

    /** 이용이 적은 새벽에 하루 한 번 실행한다. 실패해도 지워야 할 알림은 그대로 남아 다음 날 다시 지운다. */
    @Scheduled(cron = "0 30 4 * * *", zone = "Asia/Tokyo")
    public void deleteExpiredNotifications() {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusYears(RETENTION_YEARS);
        try {
            int deleted = notificationService.deleteCreatedBefore(cutoff);
            if (deleted > 0) {
                log.info("보관 기간이 지난 소식 알림 삭제. notifications={}", deleted);
            }
        } catch (RuntimeException e) {
            log.error("보관 기간이 지난 소식 알림 삭제 실패 — 다음 실행에서 다시 시도한다.", e);
        }
    }
}
