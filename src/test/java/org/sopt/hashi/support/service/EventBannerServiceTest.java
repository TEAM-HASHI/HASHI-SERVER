package org.sopt.hashi.support.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.media.MediaAssetPurpose;
import org.sopt.hashi.media.MediaAssetUse;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageStatus;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.EventBannerInfo;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.domain.EventBanner;
import org.sopt.hashi.support.domain.EventBannerLink;
import org.sopt.hashi.support.domain.EventBannerRepository;
import org.sopt.hashi.support.dto.EventBannerListResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

class EventBannerServiceTest {
    private final EventBannerRepository repository = mock(EventBannerRepository.class);
    private final MediaPort mediaPort = mock(MediaPort.class);
    private final EventBannerService service = new EventBannerService(repository, mediaPort);

    @BeforeEach
    void 이미지는_모두_READY로_조회된다() {
        given(mediaPort.findImages(anyCollection())).willAnswer(invocation -> {
            Collection<MediaImageRequest> requests = invocation.getArgument(0);
            return requests.stream().collect(Collectors.toMap(request -> request, request -> ready(request.assetId())));
        });
    }

    @Test
    void 등록하면_이미지를_사용_확정하고_비활성_배너로_저장한다() {
        UUID image = asset(1);
        given(repository.saveAndFlush(any(EventBanner.class))).will(returnsFirstArg());

        EventBannerInfo created = service.create(new EventBannerCommand(image, "https://hashi.example/event"));

        assertThat(created.active()).isFalse();
        assertThat(created.displayOrder()).isNull();
        assertThat(created.linkUrl()).isEqualTo("https://hashi.example/event");
        assertThat(created.imageUrl()).isEqualTo(url(image));
        verify(mediaPort).reconcileBindings(List.of(new MediaAssetUse(image, MediaAssetPurpose.NOTICE)), List.of());
    }

    @Test
    void 이동_주소가_잘못된_등록은_이미지를_사용_확정하기_전에_거절한다() {
        assertThatThrownBy(() -> service.create(new EventBannerCommand(asset(1), "javascript:alert(1)")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.INVALID_EVENT_BANNER));

        verify(mediaPort, never()).reconcileBindings(any(), any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void 이미지를_교체하면_새_이미지를_확정하고_이전_이미지를_사용_해제한다() {
        EventBanner banner = banner(10L, asset(1), "https://hashi.example/old", 2);
        given(repository.findForUpdate(10L)).willReturn(Optional.of(banner));

        EventBannerInfo updated = service.update(10L, new EventBannerCommand(asset(2), null));

        assertThat(updated.imageAssetId()).isEqualTo(asset(2));
        assertThat(updated.linkUrl()).isNull();
        assertThat(updated.displayOrder()).isEqualTo(2);
        verify(mediaPort).reconcileBindings(
                List.of(new MediaAssetUse(asset(2), MediaAssetPurpose.NOTICE, true)),
                List.of(new MediaAssetUse(asset(1), MediaAssetPurpose.NOTICE)));
    }

    @Test
    void 이미지는_그대로_두고_주소만_바꾸면_이미지_사용_상태를_건드리지_않는다() {
        EventBanner banner = banner(10L, asset(1), null, null);
        given(repository.findForUpdate(10L)).willReturn(Optional.of(banner));

        EventBannerInfo updated = service.update(10L, new EventBannerCommand(asset(1), "https://hashi.example/new"));

        assertThat(updated.linkUrl()).isEqualTo("https://hashi.example/new");
        verify(mediaPort, never()).reconcileBindings(any(), any());
    }

    @Test
    void 없는_배너는_수정하거나_활성화할_수_없다() {
        given(repository.findForUpdate(99L)).willReturn(Optional.empty());
        given(repository.findAllForUpdate()).willReturn(List.of(banner(1L, asset(1), null, 1)));

        assertThatThrownBy(() -> service.update(99L, new EventBannerCommand(asset(2), null)))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.EVENT_BANNER_NOT_FOUND));
        assertThatThrownBy(() -> service.activate(99L))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(SupportErrorCode.EVENT_BANNER_NOT_FOUND));
    }

    @Test
    void 앱_목록은_활성_배너의_이미지와_주소를_순서대로_담고_주소가_없으면_null이다() {
        given(repository.findActiveInOrder()).willReturn(List.of(
                banner(5L, asset(5), null, 1), banner(2L, asset(2), "https://hashi.example/notice", 2)));

        EventBannerListResponse response = service.list();

        assertThat(response.banners()).extracting(EventBannerListResponse.Item::bannerId).containsExactly(5L, 2L);
        assertThat(response.banners()).extracting(EventBannerListResponse.Item::linkUrl)
                .containsExactly(null, "https://hashi.example/notice");
        assertThat(response.banners()).extracting(EventBannerListResponse.Item::imageUrl)
                .containsExactly(url(asset(5)), url(asset(2)));
    }

    @Test
    void 이미지가_아직_준비되지_않은_배너는_이미지_주소_없이_상태만_내려준다() {
        given(repository.findActiveInOrder()).willReturn(List.of(banner(5L, asset(5), null, 1)));
        given(mediaPort.findImages(anyCollection())).willReturn(Map.of(
                new MediaImageRequest(asset(5), MediaImageRole.NOTICE_DETAIL),
                new MediaImage(asset(5), MediaImageRole.NOTICE_DETAIL, MediaImageStatus.PROCESSING, null, List.of())));

        EventBannerListResponse.Item item = service.list().banners().getFirst();

        assertThat(item.imageUrl()).isNull();
        assertThat(item.image().status()).isEqualTo(MediaImageStatus.PROCESSING);
    }

    @Test
    void media가_이미지를_돌려주지_않는_배너는_이미지_없이_내려준다() {
        given(repository.findActiveInOrder()).willReturn(List.of(banner(5L, asset(5), "https://hashi.example/a", 1)));
        given(mediaPort.findImages(anyCollection())).willReturn(Map.of());

        EventBannerListResponse.Item item = service.list().banners().getFirst();

        assertThat(item.imageUrl()).isNull();
        assertThat(item.image()).isNull();
        assertThat(item.linkUrl()).isEqualTo("https://hashi.example/a");
    }

    @Test
    void 관리자_목록은_페이지_번호와_크기를_허용_범위로_맞춘다() {
        given(repository.findAdminPage(any(Pageable.class))).willAnswer(invocation ->
                new PageImpl<>(List.of(banner(4L, asset(4), null, 1)), invocation.getArgument(0), 41));

        Page<EventBannerInfo> defaulted = service.adminList(-1, 0);
        Page<EventBannerInfo> capped = service.adminList(2, 1000);

        assertThat(defaulted.getNumber()).isZero();
        assertThat(defaulted.getSize()).isEqualTo(20);
        assertThat(defaulted.getTotalElements()).isEqualTo(41);
        assertThat(defaulted.getContent()).extracting(EventBannerInfo::bannerId).containsExactly(4L);
        assertThat(capped.getNumber()).isEqualTo(2);
        assertThat(capped.getSize()).isEqualTo(100);
        assertThat(service.adminList(Integer.MAX_VALUE, 100).getNumber()).isEqualTo(21_474_836);
        assertThat(service.adminList(Integer.MAX_VALUE, 1).getPageable().getOffset())
                .isEqualTo(Integer.MAX_VALUE);
    }

    private EventBanner banner(Long id, UUID image, String linkUrl, Integer displayOrder) {
        EventBanner banner = new EventBanner(image, EventBannerLink.of(linkUrl));
        banner.applyDisplayOrder(displayOrder);
        ReflectionTestUtils.setField(banner, "id", id);
        return banner;
    }

    private static UUID asset(int number) {
        return UUID.fromString("00000000-0000-4000-8000-00000000000" + number);
    }

    private static String url(UUID assetId) {
        return "https://cdn.hashi.test/" + assetId + "/864.webp";
    }

    private static MediaImage ready(UUID assetId) {
        return new MediaImage(assetId, MediaImageRole.NOTICE_DETAIL, MediaImageStatus.READY,
                new MediaImage.Source(url(assetId), 864, 154, "image/webp"),
                List.of(new MediaImage.SourceSet("image/webp", List.of(new MediaImage.Candidate(url(assetId), 864, 154)))));
    }
}
