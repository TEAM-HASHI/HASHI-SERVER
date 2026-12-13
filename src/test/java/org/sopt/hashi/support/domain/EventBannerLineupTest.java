package org.sopt.hashi.support.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.code.SupportErrorCode;

class EventBannerLineupTest {

    @Test
    void 아무_배너도_없는_출시_전_편성에서_첫_배너를_활성화하면_1번이_된다() {
        EventBannerLineup lineup = new EventBannerLineup(List.of()).activate(7L);

        assertThat(lineup.bannerIds()).containsExactly(7L);
        assertThat(lineup.orderOf(7L)).isEqualTo(1);
    }

    @Test
    void 새로_활성화한_배너는_맨_뒤_순서에_놓인다() {
        EventBannerLineup lineup = new EventBannerLineup(List.of(3L, 1L)).activate(2L);

        assertThat(lineup.bannerIds()).containsExactly(3L, 1L, 2L);
        assertThat(lineup.orderOf(2L)).isEqualTo(3);
    }

    @Test
    void 활성_배너가_5개면_여섯_번째_배너는_활성화할_수_없다() {
        EventBannerLineup full = new EventBannerLineup(List.of(1L, 2L, 3L, 4L, 5L));

        assertThatThrownBy(() -> full.activate(6L))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.EVENT_BANNER_ACTIVE_LIMIT));
    }

    @Test
    void 이미_활성인_배너를_다시_활성화해도_순서와_개수가_그대로다() {
        EventBannerLineup full = new EventBannerLineup(List.of(1L, 2L, 3L, 4L, 5L));

        assertThat(full.activate(2L)).isEqualTo(full);
    }

    @Test
    void 비활성화하면_뒤_배너의_순서가_당겨진다() {
        EventBannerLineup lineup = new EventBannerLineup(List.of(4L, 9L, 2L)).deactivate(9L);

        assertThat(lineup.bannerIds()).containsExactly(4L, 2L);
        assertThat(lineup.orderOf(2L)).isEqualTo(2);
        assertThat(lineup.orderOf(9L)).isNull();
    }

    @Test
    void 마지막_활성_배너는_비활성화할_수_없다() {
        EventBannerLineup last = new EventBannerLineup(List.of(4L));

        assertThatThrownBy(() -> last.deactivate(4L))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.LAST_ACTIVE_EVENT_BANNER));
    }

    @Test
    void 다른_배너를_활성화한_뒤에는_기존_마지막_배너를_비활성화할_수_있다() {
        EventBannerLineup lineup = new EventBannerLineup(List.of(4L)).activate(8L).deactivate(4L);

        assertThat(lineup.bannerIds()).containsExactly(8L);
    }

    @Test
    void 이미_비활성인_배너의_비활성화는_활성_배너가_하나뿐이어도_그대로_성공한다() {
        EventBannerLineup last = new EventBannerLineup(List.of(4L));

        assertThat(last.deactivate(5L)).isEqualTo(last);
    }

    @Test
    void 활성_배너_전체를_새_순서로_나열하면_그_순서가_노출_순서가_된다() {
        EventBannerLineup lineup = new EventBannerLineup(List.of(1L, 2L, 3L)).reorder(List.of(3L, 1L, 2L));

        assertThat(lineup.bannerIds()).containsExactly(3L, 1L, 2L);
        assertThat(lineup.orderOf(3L)).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mismatchedOrders")
    void 순서_목록이_현재_활성_배너와_다르면_거절한다(String reason, List<Long> requested) {
        EventBannerLineup lineup = new EventBannerLineup(List.of(1L, 2L, 3L));

        assertThatThrownBy(() -> lineup.reorder(requested))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.EVENT_BANNER_ORDER_MISMATCH));
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> mismatchedOrders() {
        return Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("활성 배너 누락", List.of(1L, 2L)),
                org.junit.jupiter.params.provider.Arguments.of("비활성 배너 포함", List.of(1L, 2L, 3L, 4L)),
                org.junit.jupiter.params.provider.Arguments.of("다른 배너로 대체", List.of(1L, 2L, 4L)),
                org.junit.jupiter.params.provider.Arguments.of("같은 배너 중복", List.of(1L, 2L, 2L)),
                org.junit.jupiter.params.provider.Arguments.of("빈 목록", List.of()));
    }

    @Test
    void 저장된_편성이_5개를_넘거나_중복이면_편성으로_만들_수_없다() {
        assertThatThrownBy(() -> new EventBannerLineup(List.of(1L, 2L, 3L, 4L, 5L, 6L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EventBannerLineup(List.of(1L, 1L)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
