package org.sopt.hashi.auth.internal;

import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 웹 로그아웃 이벤트 발행. 로그아웃 자체는 Redis 세션만 다뤄 DB 트랜잭션이 없는데, 모듈 이벤트 리스너는 커밋 이후에
 * 실행되고 Event Publication Registry도 발행 트랜잭션에 기록되므로 발행만 트랜잭션으로 감싼다.
 *
 * <p>발행은 로그아웃의 부가 처리다. 기기를 밝히지 않은 로그아웃은 DB에 닿지 않고 끝내고, 발행이 실패해도 예외를
 * 올리지 않는다 — 이미 세션을 폐기한 뒤라 여기서 실패를 올리면 로그아웃이 500으로 끝나고, 재시도는 폐기된 세션 때문에
 * 거부돼 클라이언트가 로그아웃을 끝낼 수 없게 된다.
 */
@Slf4j
@Component
public class LogoutEventPublisher {

    /** 로그아웃한 기기의 설치 ID를 담는 요청 헤더 — 알림 기기 등록 API와 같은 헤더다. */
    public static final String INSTALLATION_ID_HEADER = "X-Installation-Id";

    /** 임의의 헤더 값이 이벤트 저장소·로그에 쌓이지 않도록 UUID v4 표기만 발행한다. 소유 검증은 구독 모듈이 한다. */
    private static final Pattern INSTALLATION_ID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");

    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public LogoutEventPublisher(ApplicationEventPublisher eventPublisher,
                                PlatformTransactionManager transactionManager) {
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    static boolean identifiesDevice(String installationId) {
        return installationId != null && INSTALLATION_ID_PATTERN.matcher(installationId).matches();
    }

    public static UUID parseInstallationId(String installationId) {
        return identifiesDevice(installationId) ? UUID.fromString(installationId) : null;
    }

    public void publish(Long userId, String installationId) {
        publish(userId, installationId, null);
    }

    public void publish(Long userId, String installationId, String appSessionId) {
        if (!identifiesDevice(installationId)) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(status ->
                    eventPublisher.publishEvent(new UserLoggedOutEvent(userId, installationId, appSessionId)));
        } catch (RuntimeException e) {
            log.atWarn().addKeyValue("event", "auth_logout_failed")
                    .addKeyValue("exceptionType", e.getClass().getSimpleName())
                    .log("로그아웃 이벤트 발행 실패 — 로그아웃은 완료됐고 알림 기기 연결만 남는다. userId={}, errorType={}",
                            userId, e.getClass().getSimpleName());
        }
    }
}
