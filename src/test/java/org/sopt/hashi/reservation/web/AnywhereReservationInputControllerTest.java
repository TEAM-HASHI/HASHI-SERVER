package org.sopt.hashi.reservation.web;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.reservation.service.ReservationService;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 어디든 예약 식당명·주소 200자 제한이 공통 입력 오류(COMMON-400) 형식으로 응답되는지 확인한다. */
@WebMvcTest(
        controllers = ReservationController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class AnywhereReservationInputControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReservationService reservationService;

    private static String body(String name, String address) {
        return """
                {
                  "reserverName": "예약자",
                  "restaurantName": "%s",
                  "restaurantAddress": "%s",
                  "reservedAt": "2090-01-01T18:00:00",
                  "adultCount": 1, "teenCount": 0, "childCount": 0,
                  "usedPoint": 0, "amount": 4000
                }
                """.formatted(name, address);
    }

    @Test
    void 주소가_201자면_필드와_사유를_담아_400으로_거절한다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/anywhere")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("식당", "住".repeat(201))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[0].field").value("restaurantAddress"))
                .andExpect(jsonPath("$.errors[0].reason").value("식당 주소는 200자 이내입니다"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void 식당명이_201자면_400으로_거절한다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/anywhere")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("名".repeat(201), "도쿄")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("restaurantName"))
                .andExpect(jsonPath("$.errors[0].reason").value("식당명은 200자 이내입니다"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void 식당명과_주소가_200자면_예약_생성으로_넘긴다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/anywhere")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("名".repeat(200), "住".repeat(200))))
                .andExpect(status().isCreated());
    }
}
