package org.sopt.hashi.user.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.user.code.UserErrorCode;

class ReviewSaveListTest {
    private final LocalDateTime created = LocalDateTime.of(2026, 12, 16, 12, 0);
    private final ReviewSaveList list = ReviewSaveList.samples(List.of(100L, 200L), created);

    @Test
    void 해제한_식당을_다시_저장하면_가장_최근에_저장한_항목이_된다() {
        var updated = list.remove(Set.of(100L)).add(100L, created.plusHours(1));
        assertThat(updated.ids()).containsExactly(200L, 100L);
        assertThat(updated.entries().getLast().savedAt()).isEqualTo(created.plusHours(1));
        assertThat(updated.entries().getLast().savedId()).isGreaterThan(updated.entries().getFirst().savedId());
        assertThat(updated.version()).isEqualTo(2);
    }

    @Test
    void 중복_저장은_거절한다() {
        assertThatThrownBy(() -> list.add(100L, created))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.RESTAURANT_ALREADY_SAVED);
    }

    @Test
    void 저장하지_않은_식당이_섞여_있으면_일괄_해제를_거절한다() {
        assertThatThrownBy(() -> list.remove(Set.of(200L, 300L)))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.RESTAURANT_NOT_SAVED);
        assertThat(list.ids()).containsExactly(100L, 200L);
    }

    @Test
    void 모두_해제해도_샘플을_다시_채우지_않는다() {
        var empty = list.remove(Set.of(100L, 200L));
        assertThat(empty.ids()).isEmpty();
        assertThat(empty.add(300L, created).ids()).containsExactly(300L);
    }
}
