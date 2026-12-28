package org.sopt.hashi.support.web;

import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.sopt.hashi.support.code.SupportSuccessCode;
import org.sopt.hashi.support.dto.EventBannerListResponse;
import org.sopt.hashi.support.service.EventBannerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인 회원의 마이페이지에 노출할 이벤트 배너 조회. */
@RestController
@RequestMapping("/api/v1/event-banners")
public class EventBannerController {
    private final EventBannerService service;

    public EventBannerController(EventBannerService service) { this.service = service; }

    @GetMapping
    @ApiSuccess(value = SupportSuccessCode.class, codes = "EVENT_BANNER_READ")
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    public SuccessResponse<EventBannerListResponse> list() {
        return SuccessResponse.of(SupportSuccessCode.EVENT_BANNER_READ, service.list());
    }
}
