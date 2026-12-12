package org.sopt.hashi.support.service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaAssetPurpose;
import org.sopt.hashi.media.MediaAssetUse;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageSelection;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.EventBannerInfo;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.domain.EventBanner;
import org.sopt.hashi.support.domain.EventBannerLineup;
import org.sopt.hashi.support.domain.EventBannerLink;
import org.sopt.hashi.support.domain.EventBannerRepository;
import org.sopt.hashi.support.dto.EventBannerListResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마이페이지 이벤트 배너. 이미지는 공지와 같은 media 규격(purpose NOTICE, 원본 비율 유지)을 사용한다.
 * 활성 상태·순서 변경은 전체 배너 잠금으로 직렬화해 동시 요청에도 활성 개수 규칙을 지킨다.
 */
@Service
@Transactional(readOnly = true)
public class EventBannerService {
    private static final MediaAssetPurpose IMAGE_PURPOSE = MediaAssetPurpose.NOTICE;
    private static final MediaImageRole IMAGE_ROLE = MediaImageRole.NOTICE_DETAIL;

    private final EventBannerRepository repository;
    private final MediaPort mediaPort;

    public EventBannerService(EventBannerRepository repository, MediaPort mediaPort) {
        this.repository = repository;
        this.mediaPort = mediaPort;
    }

    /** 앱에 노출할 활성 배너를 설정 순서대로 반환한다. */
    public EventBannerListResponse list() {
        return new EventBannerListResponse(infos(repository.findActiveInOrder()).stream()
                .map(EventBannerListResponse.Item::from).toList());
    }

    public Page<EventBannerInfo> adminList(int page, int size) {
        int pageSize = size < 1 ? 20 : Math.min(size, 100);
        // offset(page × size)이 int 범위를 넘으면 조회가 실패하므로 표현 가능한 마지막 페이지로 맞춘다.
        int pageNumber = Math.min(Math.max(page, 0), Integer.MAX_VALUE / pageSize);
        PageRequest pageable = PageRequest.of(pageNumber, pageSize);
        Page<EventBanner> found = repository.findAdminPage(pageable);
        return new PageImpl<>(infos(found.getContent()), pageable, found.getTotalElements());
    }

    public EventBannerInfo adminDetail(Long id) {
        return info(repository.findById(id).orElseThrow(this::notFound));
    }

    @Transactional
    public EventBannerInfo create(EventBannerCommand command) {
        EventBannerLink link = EventBannerLink.of(command.linkUrl());
        mediaPort.reconcileBindings(List.of(new MediaAssetUse(command.imageAssetId(), IMAGE_PURPOSE)), List.of());
        return info(repository.saveAndFlush(new EventBanner(command.imageAssetId(), link)));
    }

    /** 이미지를 바꾸면 새 이미지를 사용 확정하고 이전 이미지는 사용 해제한다. 활성 상태와 순서는 유지한다. */
    @Transactional
    public EventBannerInfo update(Long id, EventBannerCommand command) {
        EventBannerLink link = EventBannerLink.of(command.linkUrl());
        EventBanner banner = repository.findForUpdate(id).orElseThrow(this::notFound);
        UUID previous = banner.getImageAssetId();
        if (!previous.equals(command.imageAssetId())) {
            mediaPort.reconcileBindings(
                    List.of(new MediaAssetUse(command.imageAssetId(), IMAGE_PURPOSE, true)),
                    List.of(new MediaAssetUse(previous, IMAGE_PURPOSE)));
        }
        banner.change(command.imageAssetId(), link);
        repository.flush();
        return info(banner);
    }

    @Transactional
    public EventBannerInfo activate(Long id) {
        return info(arrange(id, lineup -> lineup.activate(id)));
    }

    @Transactional
    public EventBannerInfo deactivate(Long id) {
        return info(arrange(id, lineup -> lineup.deactivate(id)));
    }

    @Transactional
    public List<EventBannerInfo> reorder(List<Long> orderedBannerIds) {
        List<EventBanner> banners = repository.findAllForUpdate();
        apply(banners, lineupOf(banners).reorder(orderedBannerIds));
        return infos(active(banners));
    }

    private EventBanner arrange(Long id, UnaryOperator<EventBannerLineup> change) {
        List<EventBanner> banners = repository.findAllForUpdate();
        EventBanner target = banners.stream().filter(banner -> banner.getId().equals(id)).findFirst()
                .orElseThrow(this::notFound);
        apply(banners, change.apply(lineupOf(banners)));
        return target;
    }

    private EventBannerLineup lineupOf(List<EventBanner> banners) {
        return new EventBannerLineup(active(banners).stream().map(EventBanner::getId).toList());
    }

    private List<EventBanner> active(List<EventBanner> banners) {
        return banners.stream().filter(EventBanner::isActive)
                .sorted(Comparator.comparing(EventBanner::getDisplayOrder)).toList();
    }

    private void apply(List<EventBanner> banners, EventBannerLineup next) {
        List<EventBanner> moved = banners.stream()
                .filter(banner -> !Objects.equals(banner.getDisplayOrder(), next.orderOf(banner.getId()))).toList();
        if (moved.isEmpty()) {
            return;
        }
        // 순서를 맞바꾸는 중간에 display_order 유일 제약과 충돌하지 않도록 바뀌는 행을 먼저 비운다.
        // 두 flush는 같은 트랜잭션이라 중간 상태는 외부에 보이지 않는다.
        moved.forEach(banner -> banner.applyDisplayOrder(null));
        repository.flush();
        moved.forEach(banner -> banner.applyDisplayOrder(next.orderOf(banner.getId())));
        repository.flush();
    }

    private EventBannerInfo info(EventBanner banner) {
        return infos(List.of(banner)).getFirst();
    }

    private List<EventBannerInfo> infos(List<EventBanner> banners) {
        List<MediaImageRequest> requests = banners.stream()
                .map(banner -> new MediaImageRequest(banner.getImageAssetId(), IMAGE_ROLE)).toList();
        Map<MediaImageRequest, MediaImage> images = requests.isEmpty() ? Map.of() : mediaPort.findImages(requests);
        return banners.stream().map(banner -> {
            MediaImageSelection image = MediaImageSelection.from(ImageReference.asset(banner.getImageAssetId()),
                    images.get(new MediaImageRequest(banner.getImageAssetId(), IMAGE_ROLE)));
            return new EventBannerInfo(banner.getId(), banner.getImageAssetId(), image.url(), image.image(),
                    banner.getLinkUrl(), banner.isActive(), banner.getDisplayOrder(),
                    banner.getCreatedAt(), banner.getUpdatedAt());
        }).toList();
    }

    private BusinessException notFound() {
        return new BusinessException(SupportErrorCode.EVENT_BANNER_NOT_FOUND);
    }
}
