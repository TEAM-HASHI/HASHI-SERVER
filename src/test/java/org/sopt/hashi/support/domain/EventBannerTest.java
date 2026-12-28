package org.sopt.hashi.support.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventBannerTest {
    private static final UUID IMAGE = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Test
    void 새_배너는_비활성이고_이동_주소는_선택이다() {
        EventBanner banner = new EventBanner(IMAGE, EventBannerLink.of(null));

        assertThat(banner.isActive()).isFalse();
        assertThat(banner.getDisplayOrder()).isNull();
        assertThat(banner.getLinkUrl()).isNull();
    }

    @Test
    void 이미지와_주소를_바꿔도_활성_상태와_순서는_유지한다() {
        EventBanner banner = new EventBanner(IMAGE, EventBannerLink.of("https://hashi.example/a"));
        banner.applyDisplayOrder(2);
        UUID replaced = UUID.fromString("00000000-0000-4000-8000-000000000002");

        banner.change(replaced, EventBannerLink.of(null));

        assertThat(banner.getImageAssetId()).isEqualTo(replaced);
        assertThat(banner.getLinkUrl()).isNull();
        assertThat(banner.isActive()).isTrue();
        assertThat(banner.getDisplayOrder()).isEqualTo(2);
    }

    @Test
    void 순서를_비우면_비활성이_된다() {
        EventBanner banner = new EventBanner(IMAGE, EventBannerLink.of(null));
        banner.applyDisplayOrder(1);

        banner.applyDisplayOrder(null);

        assertThat(banner.isActive()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 6})
    void 노출_순서는_1부터_5까지만_가질_수_있다(int order) {
        EventBanner banner = new EventBanner(IMAGE, EventBannerLink.of(null));

        assertThatThrownBy(() -> banner.applyDisplayOrder(order)).isInstanceOf(IllegalArgumentException.class);
    }
}
