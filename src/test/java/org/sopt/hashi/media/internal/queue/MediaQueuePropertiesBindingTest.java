package org.sopt.hashi.media.internal.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sopt.hashi.media.internal.metrics.MediaPipelineMetrics;
import org.sopt.hashi.media.service.MediaTransformResultService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;

class MediaQueuePropertiesBindingTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(MediaQueuePropertiesConfig.class);

    @Test
    void 기본값은_queue를_비활성화하고_URL을_요구하지_않는다() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(MediaQueueProperties.class)).satisfies(properties -> {
                assertThat(properties.enabled()).isFalse();
                assertThat(properties.requestQueueUrl()).isNull();
                assertThat(properties.resultQueueUrl()).isNull();
                assertThat(properties.publisherCorePoolSize()).isEqualTo(2);
                assertThat(properties.publisherMaxPoolSize()).isEqualTo(4);
                assertThat(properties.publisherQueueCapacity()).isEqualTo(100);
                assertThat(properties.publisherShutdownAwait()).hasSeconds(20);
            });
        });
    }

    @Test
    void queue를_활성화하면_두_URL이_모두_필수다() {
        contextRunner
                .withPropertyValues(
                        "hashi.media.queue.enabled=true",
                        "hashi.media.queue.request-queue-url=https://sqs.ap-northeast-2.amazonaws.com/1/request"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @CsvSource({", true", "false, false", "true, true"})
    void 결과_소비만_중단해도_변환_요청은_발행할_수_있다(String consumer, boolean listening) {
        var runner = contextRunner
                .withUserConfiguration(SqsMediaTransformRequestPublisher.class, MediaTransformResultListener.class)
                .withBean(ObjectMapper.class)
                .withBean(SqsAsyncClient.class, () -> mock(SqsAsyncClient.class))
                .withBean(MediaPipelineMetrics.class, () -> mock(MediaPipelineMetrics.class))
                .withBean(MediaTransformResultParser.class, () -> mock(MediaTransformResultParser.class))
                .withBean(MediaTransformResultService.class, () -> mock(MediaTransformResultService.class))
                .withPropertyValues("hashi.media.queue.enabled=true",
                        "hashi.media.queue.request-queue-url=https://sqs.example.invalid/request",
                        "hashi.media.queue.result-queue-url=https://sqs.example.invalid/result");
        if (consumer != null) {
            runner = runner.withPropertyValues("hashi.media.queue.consumer.enabled=" + consumer);
        }
        runner.run(context -> {
            assertThat(context).hasSingleBean(MediaTransformRequestPublisher.class);
            assertThat(context.getBeansOfType(MediaTransformResultListener.class)).hasSize(listening ? 1 : 0);
        });
    }
}
