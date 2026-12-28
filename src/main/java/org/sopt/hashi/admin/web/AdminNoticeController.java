package org.sopt.hashi.admin.web;

import org.sopt.hashi.admin.code.AdminSuccessCode;
import org.sopt.hashi.admin.service.AdminNoticeService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiErrorResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.sopt.hashi.admin.dto.SaveNoticeRequest;
import org.sopt.hashi.admin.dto.SendNoticePushRequest;
import org.sopt.hashi.admin.dto.AdminNoticeResponse;
import org.sopt.hashi.admin.dto.AdminNoticeListResponse;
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

/** ADMIN 전용 공지 관리. PUT은 전체 내용·이미지 순서 교체다. */
@RestController
@RequestMapping("/api/v1/admin/notices")
public class AdminNoticeController {
    private final AdminNoticeService service;
    public AdminNoticeController(AdminNoticeService service) { this.service = service; }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @ApiSuccess(value = AdminSuccessCode.class, codes = "NOTICE_CREATED")
    @ApiErrorResponse(status = HttpStatus.BAD_REQUEST, code = "SUPPORT-002", message = "공지사항 입력값이 올바르지 않습니다")
    public SuccessResponse<AdminNoticeResponse> create(@Valid @RequestBody SaveNoticeRequest request) {
        return SuccessResponse.of(AdminSuccessCode.NOTICE_CREATED, service.create(request.toCommand()));
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PutMapping("/{noticeId}")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "NOTICE_UPDATED")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-001", message = "공지사항을 찾을 수 없습니다")
    public SuccessResponse<AdminNoticeResponse> update(@PathVariable Long noticeId, @Valid @RequestBody SaveNoticeRequest request) {
        return SuccessResponse.of(AdminSuccessCode.NOTICE_UPDATED, service.update(noticeId, request.toCommand()));
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PostMapping("/{noticeId}/publication")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "NOTICE_PUBLISHED")
    public SuccessResponse<AdminNoticeResponse> publish(@PathVariable Long noticeId) {
        return SuccessResponse.of(AdminSuccessCode.NOTICE_PUBLISHED, service.publish(noticeId));
    }

    @Operation(summary = "공지 푸시 발송",
            description = "게시된 공지의 푸시를 보냅니다. 게시·수정만으로는 푸시가 나가지 않고, 이 API를 호출할 때마다 한 번 발송합니다. "
                    + "같은 공지는 마지막 요청 뒤 1분이 지나야 다시 보낼 수 있고, 그 전의 요청은 409(SUPPORT-014)로 거절합니다. "
                    + "푸시 제목은 공지 제목 그대로이고 본문은 입력값입니다. 전체 알림을 켠 기기가 대상이며(로그인 여부 무관), "
                    + "advertising이 true면 그중 광고성 정보 수신에 동의한 기기에만 보냅니다. 발송은 요청 뒤 비동기로 진행됩니다.")
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @PostMapping("/{noticeId}/push")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @ApiSuccess(value = AdminSuccessCode.class, codes = "NOTICE_PUSH_REQUESTED")
    @ApiErrorResponse(status = HttpStatus.NOT_FOUND, code = "SUPPORT-001", message = "공지사항을 찾을 수 없습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "SUPPORT-013", message = "게시된 공지만 푸시를 보낼 수 있습니다")
    @ApiErrorResponse(status = HttpStatus.CONFLICT, code = "SUPPORT-014",
            message = "방금 푸시 발송을 요청한 공지입니다. 1분 뒤에 다시 시도해주세요")
    public SuccessResponse<Void> sendPush(@PathVariable Long noticeId, @Valid @RequestBody SendNoticePushRequest request) {
        service.sendPush(noticeId, request.toCommand());
        return SuccessResponse.of(AdminSuccessCode.NOTICE_PUSH_REQUESTED, null);
    }
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @DeleteMapping("/{noticeId}")
    @ApiSuccess(value = AdminSuccessCode.class, codes = "NOTICE_DELETED")
    public SuccessResponse<Void> delete(@PathVariable Long noticeId) {
        service.delete(noticeId);
        return SuccessResponse.of(AdminSuccessCode.NOTICE_DELETED, null);
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @GetMapping("/{noticeId}")
    @ApiSuccess(value = CommonSuccessCode.class, codes = "OK")
    public SuccessResponse<AdminNoticeResponse> detail(@PathVariable Long noticeId) {
        return SuccessResponse.of(CommonSuccessCode.OK, service.detail(noticeId));
    }

    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @GetMapping
    @ApiSuccess(value = CommonSuccessCode.class, codes = "OK")
    public SuccessResponse<AdminNoticeListResponse> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return SuccessResponse.of(CommonSuccessCode.OK, service.list(page, size));
    }
}
