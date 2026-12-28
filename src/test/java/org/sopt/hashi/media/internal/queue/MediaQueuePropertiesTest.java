package org.sopt.hashi.media.internal.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class MediaQueuePropertiesTest {
    @Test
    void queue_URL의_앞뒤_공백을_제거한다() {
        var properties = new MediaQueueProperties(true, " https://sqs.example.com/request ",
                " https://sqs.example.com/result ", 0, 0, 0, null);

        assertThat(properties.requestQueueUrl()).isEqualTo("https://sqs.example.com/request");
        assertThat(properties.resultQueueUrl()).isEqualTo("https://sqs.example.com/result");
    }

    @Test
    void 최대_pool이_기본_pool보다_작으면_설정을_거부한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MediaQueueProperties(false, null, null, 4, 2, 0, null));
    }

    @Test
    void 활성화한_요청_URL이_공백뿐이면_거부한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MediaQueueProperties(true, "  ", "https://sqs.example.com/result",
                        0, 0, 0, null));
    }

    @Test
    void 발행_대기열의_음수_용량은_기본값으로_대체하지_않는다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MediaQueueProperties(false, null, null, 0, 0, -1, null));
    }

    @Test
    void 발행_종료_대기시간이_0이면_거부한다() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new MediaQueueProperties(false, null, null, 0, 0, 0, Duration.ZERO));
    }
}
