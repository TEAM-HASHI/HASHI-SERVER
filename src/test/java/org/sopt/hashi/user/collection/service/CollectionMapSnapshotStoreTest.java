package org.sopt.hashi.user.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.user.collection.domain.RestaurantCollectionRepository;
import org.sopt.hashi.user.collection.domain.RestaurantCollectionRepository.CurrentMapState;
import org.sopt.hashi.user.collection.service.CollectionMapSnapshotStore.Snapshot;

class CollectionMapSnapshotStoreTest {
    private final RestaurantCollectionRepository collections = mock(RestaurantCollectionRepository.class);
    private final MemberRestaurantSaves saves = mock(MemberRestaurantSaves.class);
    private final CollectionMapSnapshotStore store = new CollectionMapSnapshotStore(collections, saves);

    @ParameterizedTest
    @CsvSource({"7, 2", "8, 0"})
    void 저장이_바뀌면_컬렉션과_저장_버전_합이_같아도_이전_지도를_거절한다(long version, long saveVersion) {
        var snapshot = new Snapshot(1L, 7L, List.of(901L), 1L);
        collection("PRIVATE", version);
        when(saves.saveVersion(1L)).thenReturn(saveVersion);
        assertThatThrownBy(() -> store.validate(snapshot, 2L))
                .hasFieldOrPropertyWithValue("errorCode", CommonErrorCode.CONFLICT);
    }

    @Test
    void 타인의_공개_지도는_조회자의_세션_저장_변경과_무관하다() {
        var snapshot = new Snapshot(1L, 7L, List.of(901L), null);
        collection("PUBLIC", 7L);
        when(saves.saveVersion(1L)).thenReturn(2L);
        store.validate(snapshot, 3L);
        assertThat(snapshot.version()).isEqualTo(7L);
    }

    private void collection(String visibility, long version) {
        var current = mock(CurrentMapState.class);
        when(current.getVisibility()).thenReturn(visibility);
        when(current.getUserId()).thenReturn(2L);
        when(current.getCollectionVersion()).thenReturn(version);
        when(collections.findCurrentMapState(1L)).thenReturn(Optional.of(current));
    }
}
