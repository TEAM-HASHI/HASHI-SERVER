package org.sopt.hashi.user.recent.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.recent.dto.RecentRestaurantListResponse;
import org.sopt.hashi.user.recent.dto.RecentRestaurantRequest;
import org.sopt.hashi.user.recent.service.RecentRestaurantHistory;
import org.sopt.hashi.user.recent.service.RecentRestaurantService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/users/me/recent-restaurants")
class RecentRestaurantController {
    private final RecentRestaurantHistory history;
    private final RecentRestaurantService service;

    RecentRestaurantController(RecentRestaurantHistory history, RecentRestaurantService service) {
        this.history = history;
        this.service = service;
    }

    @Operation(summary = "최근 본 맛집 조회", description = "검색은 첫 10곳을 사용합니다. 마이는 nextCursor로 10곳씩 이어서 조회합니다.")
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @GetMapping
    public SuccessResponse<RecentRestaurantListResponse> list(@Size(max = 80) @RequestParam(required = false) String cursor) {
        return SuccessResponse.of(CommonSuccessCode.OK, history.list(cursor));
    }

    @Operation(summary = "비회원 최근 본 맛집 병합", description = """
            로그인한 회원에게 최신순으로 최대 50건을 병합합니다. 시각은 ISO-8601이며 기기 시계가 최대 5분 빠른 경우 원래 시각을 유지합니다.
            1970년 이전이거나 허용 오차를 넘는 시각은 기록 시각이 없는 것으로 처리합니다.
            시각이 없는 이전 버전 기록은 기존 이력 뒤에 입력 순서로 추가합니다. 삭제되거나 없는 식당은 생략합니다.
            병합은 새 가져오기로 처리하므로, 회원이 다른 화면이나 기기에서 삭제한 식당도 병합 요청에 있으면 다시 추가됩니다.
            앱은 2xx 응답을 받은 뒤에만 기기 이력을 비웁니다. 응답을 받지 못하면 같은 이력을 그대로 다시 보냅니다.
            이미 반영된 식당은 중복 추가되지 않고 더 최근 시각만 남습니다. 단, 첫 요청에서 허용 오차를 넘어 시각 없이 저장된 기록은
            재전송 시점에 시각이 유효해지면 그 시각으로 순위가 바뀔 수 있습니다.
            """)
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @PostMapping("/merge")
    public SuccessResponse<Void> merge(@Valid @RequestBody RecentRestaurantRequest request) {
        service.merge(request);
        return SuccessResponse.of(CommonSuccessCode.OK);
    }

    @Operation(summary = "최근 본 맛집 개별 삭제", description = """
            로그인한 회원의 이력에서 식당 하나를 삭제합니다. 검색과 마이가 같은 계정 이력을 사용하므로 두 화면에서 함께 사라집니다.
            이력에 없는 식당이어도 성공으로 응답합니다. 식당과 저장 컬렉션은 변경하지 않습니다.
            """)
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN", "INVALID_INPUT"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @DeleteMapping("/{restaurantId}")
    public SuccessResponse<Void> delete(@PathVariable @Positive Long restaurantId) {
        service.delete(restaurantId);
        return SuccessResponse.of(CommonSuccessCode.OK);
    }

    @Operation(summary = "최근 본 맛집 전체 삭제", description = """
            로그인한 회원의 최근 본 맛집 이력을 모두 삭제합니다. 화면에 보인 10곳이 아니라 계정에 남은 이력 전체가 대상입니다.
            이력이 없어도 성공으로 응답합니다. 식당과 저장 컬렉션은 변경하지 않습니다.
            """)
    @ApiException(value = CommonErrorCode.class, codes = {"UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = UserErrorCode.class, codes = {"NOT_FOUND"})
    @DeleteMapping
    public SuccessResponse<Void> deleteAll() {
        service.deleteAll();
        return SuccessResponse.of(CommonSuccessCode.OK);
    }
}
