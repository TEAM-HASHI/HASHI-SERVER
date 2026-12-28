package org.sopt.hashi.notification.internal.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class NotificationPushConfigTest {

    private final NotificationPushConfig config = new NotificationPushConfig();
    private final ThreadPoolTaskExecutor executor = config.notificationPushExecutor();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        executor.shutdown();
    }

    @Test
    void 대기열이_가득_차도_제출한_쪽에_예외를_올리지_않고_넘친_작업은_실행하지_않는다() throws Exception {
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        AtomicInteger executed = new AtomicInteger();
        int capacity = executor.getMaxPoolSize() + executor.getQueueCapacity();

        for (int index = 0; index < capacity + 5; index++) {
            assertThatCode(() -> executor.execute(() -> {
                awaitRelease();
                executed.incrementAndGet();
            })).doesNotThrowAnyException();
        }
        release.countDown();
        executor.shutdown();

        assertThat(executor.getThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(executed.get()).isEqualTo(capacity);
    }

    @Test
    void 종료한_뒤에_제출해도_예외를_올리지_않는다() {
        executor.initialize();
        executor.shutdown();

        assertThatCode(() -> executor.execute(() -> { })).doesNotThrowAnyException();
    }

    @Test
    void 서비스_계정_키가_비었거나_형식이_틀리면_발송기를_만들지_못해_기동을_막는다() {
        String notJson = Base64.getEncoder().encodeToString("not-json".getBytes(StandardCharsets.UTF_8));

        for (String invalid : new String[] {"", notJson}) {
            assertThatThrownBy(() -> config.fcmPushSender(invalid)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void 줄바꿈이_섞인_Base64_서비스_계정_키로도_FCM_발송기를_만든다() throws Exception {
        // 실제 키 형식(PKCS#8 RSA 개인 키가 든 JSON)으로 Firebase 초기화까지 실행한다 — 네트워크 호출은 없다
        assertThat(config.fcmPushSender(serviceAccountKeyBase64())).isInstanceOf(FcmPushSender.class);
        assertThat(config.fcmPushSender(serviceAccountKeyBase64())).isInstanceOf(FcmPushSender.class);
    }

    /** {@code base64} 명령의 기본 출력처럼 76자마다 줄을 바꾼 값. */
    private String serviceAccountKeyBase64() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String privateKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        String json = """
                {
                  "type": "service_account",
                  "project_id": "hashi-test",
                  "private_key_id": "test-key-id",
                  "private_key": "-----BEGIN PRIVATE KEY-----\\n%s\\n-----END PRIVATE KEY-----\\n",
                  "client_email": "push-test@hashi-test.iam.gserviceaccount.com",
                  "client_id": "1",
                  "token_uri": "https://oauth2.googleapis.com/token"
                }
                """.formatted(privateKey);
        return Base64.getMimeEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private void awaitRelease() {
        try {
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
