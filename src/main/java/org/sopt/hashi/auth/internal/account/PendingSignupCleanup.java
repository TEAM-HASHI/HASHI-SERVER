package org.sopt.hashi.auth.internal.account;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnExpression("${hashi.scheduling.enabled:${spring.flyway.enabled:true}}")
public class PendingSignupCleanup {
    private final AuthAccountRepository accounts;

    PendingSignupCleanup(AuthAccountRepository accounts) {
        this.accounts = accounts;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    @Transactional
    public void purgeExpiredSignups() {
        accounts.deleteExpiredSignups();
    }
}
