package org.sopt.hashi.media.internal.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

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
}
