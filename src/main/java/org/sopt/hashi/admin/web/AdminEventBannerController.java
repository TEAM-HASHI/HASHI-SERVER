package org.sopt.hashi.admin.web;

import jakarta.validation.Valid;
import org.sopt.hashi.admin.code.AdminSuccessCode;
import org.sopt.hashi.admin.dto.AdminActiveEventBannersResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerListResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerResponse;
import org.sopt.hashi.admin.dto.ReorderEventBannersRequest;
import org.sopt.hashi.admin.dto.SaveEventBannerRequest;
import org.sopt.hashi.admin.service.AdminEventBannerService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiErrorResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * ADMIN 전용 마이페이지 이벤트 배너 관리.
 * 새 배너는 비활성으로 등록하고, 활성화·비활성화와 순서 변경은 별도 요청으로 한다.
 */
@RestController
@RequestMapping("/api/v1/admin/event-banners")
public class AdminEventBannerController {
    private final AdminEventBannerService service;
    public AdminEventBannerController(AdminEventBannerService service) { this.service = service; }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @ApiSuccess(value = AdminSuccessCode.class, codes = "EVENT_BANNER_CREATED")
    @ApiErrorResponse(status = HttpStatus.BAD_REQUEST, code = "SUPPORT-009", message = "이벤트 배너 입력값이 올바르지 않습니다")
    public SuccessResponse<AdminEventBannerResponse> create(@Valid @RequestBody SaveEventBannerRequest request) {
        return SuccessResponse.of(AdminSuccessCode.EVENT_BANNER_CREATED, service.create(request.toCommand()));
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PutMapping("/{bannerId}")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "EVENT_BANNER_UPDATED")
    @ApiErrorResponse(status = HttpStatus.BAD_REQUEST, code = "SUPPORT-009", message = "이벤트 배너 입력값이 올바르지 않습니다")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-008", message = "이벤트 배너를 찾을 수 없습니다")
    public SuccessResponse<AdminEventBannerResponse> update(@PathVariable Long bannerId,
            @Valid @RequestBody SaveEventBannerRequest request) {
        return SuccessResponse.of(AdminSuccessCode.EVENT_BANNER_UPDATED, service.update(bannerId, request.toCommand()));
    }

    /** 맨 뒤 순서로 활성화한다. 이미 활성인 배너는 그대로 성공한다. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @PutMapping("/{bannerId}/activation")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "EVENT_BANNER_ACTIVATED")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-008", message = "이벤트 배너를 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "SUPPORT-010", message = "활성 배너는 최대 5개입니다. 다른 배너를 비활성화한 뒤 다시 시도해주세요")
    public SuccessResponse<AdminEventBannerResponse> activate(@PathVariable Long bannerId) {
        return SuccessResponse.of(AdminSuccessCode.EVENT_BANNER_ACTIVATED, service.activate(bannerId));
    }

    /** 비활성화하고 뒤 배너의 순서를 당긴다. 이미 비활성인 배너는 그대로 성공한다. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @DeleteMapping("/{bannerId}/activation")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "EVENT_BANNER_DEACTIVATED")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-008", message = "이벤트 배너를 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "SUPPORT-011", message = "마지막 활성 배너는 비활성화할 수 없습니다. 다른 배너를 먼저 활성화해주세요")
    public SuccessResponse<AdminEventBannerResponse> deactivate(@PathVariable Long bannerId) {
        return SuccessResponse.of(AdminSuccessCode.EVENT_BANNER_DEACTIVATED, service.deactivate(bannerId));
    }

    /** 현재 활성 배너 전체를 새 순서로 나열한다. 응답은 반영된 활성 배너 목록이다. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PutMapping("/active-order")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "EVENT_BANNER_REORDERED")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "SUPPORT-012", message = "순서 목록이 현재 활성 배너와 일치하지 않습니다. 목록을 다시 조회해주세요")
    public SuccessResponse<AdminActiveEventBannersResponse> reorder(@Valid @RequestBody ReorderEventBannersRequest request) {
        return SuccessResponse.of(AdminSuccessCode.EVENT_BANNER_REORDERED, service.reorder(request.bannerIds()));
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @GetMapping("/{bannerId}")
    @ApiSuccess(value = CommonSuccessCode.class, codes = "OK")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-008", message = "이벤트 배너를 찾을 수 없습니다")
    public SuccessResponse<AdminEventBannerResponse> detail(@PathVariable Long bannerId) {
        return SuccessResponse.of(CommonSuccessCode.OK, service.detail(bannerId));
    }

    /** 활성 배너를 노출 순서대로, 이어서 비활성 배너를 최근 등록순으로 반환한다. */
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @GetMapping
    @ApiSuccess(value = CommonSuccessCode.class, codes = "OK")
    public SuccessResponse<AdminEventBannerListResponse> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return SuccessResponse.of(CommonSuccessCode.OK, service.list(page, size));
    }
}
