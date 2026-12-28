package org.sopt.hashi.notification.internal.push;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.domain.NoticePushDispatchRepository;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.notification.domain.NotificationRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 푸시 발송 구성. 켜지 않으면 발송 리스너가 없어 발송 요청 이벤트가 저장되지 않고, 소식 알림은 알림함에만 쌓인다.
 * 서비스 계정 키가 준비된 환경에서만 {@code hashi.notification.push.enabled=true}로 켠다(ADR 0006).
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "hashi.notification.push.enabled", havingValue = "true")
class NotificationPushConfig {

    static final String PUSH_EXECUTOR = "notificationPushExecutor";

    private static final String FIREBASE_APP_NAME = "hashi-notification-push";
    private static final int WORKERS = 2;
    /** FCM 연결과 응답을 각각 기다리는 한도 — 응답 없는 호출이 워커를 붙잡아 두지 않게 한다. */
    private static final int FCM_TIMEOUT_MILLIS = 5_000;

    /**
     * 호출 한 건이 최악 10초(연결 5초 + 응답 5초)이므로, 워커 둘이 대기열 8건을 비우는 데 최대 50초가 걸린다.
     * 재제출 기준(발행 60초 뒤)보다 짧게 잡아 아직 대기 중인 요청이 다시 제출되지 않게 한다.
     */
    private static final int QUEUE_CAPACITY = 8;

    @Bean
    PushSender fcmPushSender(
            @Value("${hashi.notification.push.fcm.credentials-base64}") String credentialsBase64) {
        return new FcmPushSender(FirebaseMessaging.getInstance(firebaseApp(credentialsBase64)));
    }

    @Bean
    NotificationPushDelivery notificationPushDelivery(NotificationRepository notificationRepository,
                                                      NotificationDeviceRepository deviceRepository,
                                                      PushSender pushSender,
                                                      @Qualifier("japanClock") Clock clock) {
        return new NotificationPushDelivery(notificationRepository, deviceRepository, pushSender, clock);
    }

    @Bean
    NotificationPushListener notificationPushListener(NotificationPushDelivery delivery) {
        return new NotificationPushListener(delivery);
    }

    @Bean
    NoticePushDelivery noticePushDelivery(NoticePushDispatchRepository dispatchRepository,
                                          NotificationDeviceRepository deviceRepository,
                                          PushSender pushSender,
                                          @Qualifier("japanClock") Clock clock) {
        return new NoticePushDelivery(dispatchRepository, deviceRepository, pushSender, clock);
    }

    @Bean
    NoticePushListener noticePushListener(NoticePushDelivery delivery) {
        return new NoticePushListener(delivery);
    }

    @Bean
    NotificationPushRecovery notificationPushRecovery(IncompleteEventPublications incompletePublications,
                                                      @Qualifier("japanClock") Clock clock) {
        return new NotificationPushRecovery(incompletePublications, clock);
    }

    @Bean(name = PUSH_EXECUTOR)
    ThreadPoolTaskExecutor notificationPushExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(WORKERS);
        executor.setMaxPoolSize(WORKERS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("notification-push-");
        // 대기열이 찼거나 종료 중이면 예외 없이 버린다 — 제출은 알림을 만든 트랜잭션의 커밋 직후에 일어나, 예외를 올리면
        // 이미 커밋된 요청이 실패로 끝난다. 버린 요청은 미완료 publication으로 남아 재제출기가 다시 보낸다.
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("푸시 실행기가 발송 요청을 받지 못했다(대기열 초과 또는 종료 중) — 재제출기가 다시 보낸다."));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        return executor;
    }

    private FirebaseApp firebaseApp(String credentialsBase64) {
        boolean isInitialized = FirebaseApp.getApps().stream()
                .anyMatch(app -> FIREBASE_APP_NAME.equals(app.getName()));
        if (isInitialized) {
            return FirebaseApp.getInstance(FIREBASE_APP_NAME);
        }
        try {
            GoogleCredentials credentials = GoogleCredentials.fromStream(
                    new ByteArrayInputStream(Base64.getMimeDecoder().decode(credentialsBase64.strip())));
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(credentials)
                    .setConnectTimeout(FCM_TIMEOUT_MILLIS)
                    .setReadTimeout(FCM_TIMEOUT_MILLIS)
                    .build();
            return FirebaseApp.initializeApp(options, FIREBASE_APP_NAME);
        } catch (IOException e) {
            throw new UncheckedIOException("FCM 서비스 계정 키를 읽을 수 없다", e);
        }
    }
}
