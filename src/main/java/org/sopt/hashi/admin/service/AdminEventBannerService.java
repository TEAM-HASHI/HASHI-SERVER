package org.sopt.hashi.admin.service;

import java.util.List;
import org.sopt.hashi.admin.dto.AdminActiveEventBannersResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerListResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerResponse;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.SupportPort;
import org.springframework.stereotype.Service;

/** 관리자 진입점. 활성 개수·순서 규칙과 media transaction은 support가 처리한다. */
@Service
public class AdminEventBannerService {
    private final SupportPort port;
    public AdminEventBannerService(SupportPort port) { this.port = port; }
    public AdminEventBannerResponse create(EventBannerCommand command) {
        return AdminEventBannerResponse.from(port.createEventBanner(command));
    }
    public AdminEventBannerResponse update(Long id, EventBannerCommand command) {
        return AdminEventBannerResponse.from(port.updateEventBanner(id, command));
    }
    public AdminEventBannerResponse activate(Long id) { return AdminEventBannerResponse.from(port.activateEventBanner(id)); }
    public AdminEventBannerResponse deactivate(Long id) { return AdminEventBannerResponse.from(port.deactivateEventBanner(id)); }
    public AdminActiveEventBannersResponse reorder(List<Long> bannerIds) {
        return AdminActiveEventBannersResponse.from(port.reorderEventBanners(bannerIds));
    }
    public AdminEventBannerResponse detail(Long id) { return AdminEventBannerResponse.from(port.findEventBannerByAdmin(id)); }
    public AdminEventBannerListResponse list(int page, int size) {
        return AdminEventBannerListResponse.from(port.findEventBannersByAdmin(page, size));
    }
}
