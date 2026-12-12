package org.sopt.hashi.support.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.code.SupportErrorCode;

class EventBannerLinkTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void 주소를_입력하지_않으면_이동_주소_없는_배너다(String input) {
        assertThat(EventBannerLink.of(input).url()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://hashi.example/events/1?from=mypage#top", "http://hashi.example/notices/3",
            "https://hashi.example/%EC%9D%B4%EB%B2%A4%ED%8A%B8",
            "HTTPS://hashi.example", "https://hashi.example:65535/event"})
    void host가_있는_http와_https_주소는_입력한_그대로_저장한다(String input) {
        assertThat(EventBannerLink.of(input).url()).isEqualTo(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "javascript:alert(1)", "hashi://events/1", "/notices/3", "//evil.example/path", "https:///no-host",
            "https://user:pw@hashi.example", "https://hashi.example/a b", " https://hashi.example",
            "https://hashi.example\\@evil.example", "https://hashi.example/\n", "notaurl",
            "https://hashi.example/이벤트", "https://hashi.example/\u200Bhidden", "https://hashi.example/\u202Egnp.exe",
            "https://한국.example/event", "https://hashi.example:65536/event", "https://hashi.example:99999/event"})
    void 앱이_그대로_열_수_없거나_위험한_주소는_거절한다(String input) {
        assertThatThrownBy(() -> EventBannerLink.of(input))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.INVALID_EVENT_BANNER));
    }

    @Test
    void 주소는_2000자까지_받는다() {
        String prefix = "https://hashi.example/";
        String longest = prefix + "a".repeat(EventBannerLink.MAX_LENGTH - prefix.length());

        assertThat(EventBannerLink.of(longest).url()).hasSize(2000);
        assertThatThrownBy(() -> EventBannerLink.of(longest + "a")).isInstanceOf(BusinessException.class);
    }
}
