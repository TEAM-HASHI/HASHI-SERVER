package org.sopt.hashi.reservation.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.service.ReservationService;
import org.sopt.hashi.shared.error.BusinessException;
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

/** 재요청 API의 요청 계약(이전 버전 본문 호환·검증)과 오류 응답(410/013, 409/012, 409/015, 400/014)을 확인한다. */
@WebMvcTest(
        controllers = ReservationController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ReservationRebookControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReservationService reservationService;

    @Test
    void 이전_버전_앱의_방문_일시와_포인트만_있는_본문을_받는다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":500}"))
                .andExpect(status().isOk());
        verify(reservationService).rebook(eq(3L), argThat(request -> !request.hasReservationInfo()
                && request.reservedAt().equals(LocalDateTime.of(2090, 4, 2, 19, 0))
                && request.usedPoint() == 500L));
    }

    @Test
    void 작성_증명을_함께_받아_서비스에_넘긴다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":0,"
                                + "\"rebookToken\":\"3f2b8c1e-6a7d-4e0f-9b1a-2c3d4e5f6a7b\"}"))
                .andExpect(status().isOk());
        verify(reservationService).rebook(eq(3L), argThat(request ->
                "3f2b8c1e-6a7d-4e0f-9b1a-2c3d4e5f6a7b".equals(request.rebookToken())));
    }

    @Test
    void 예약자명만_보내면_400으로_거절한다() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":0,\"reserverName\":\"예약자\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));
        verifyNoInteractions(reservationService);
    }

    @Test
    void 유효기간이_지나면_410과_RESERVATION_013을_준다() throws Exception {
        given(reservationService.startRebook(3L))
                .willThrow(new BusinessException(ReservationErrorCode.ALTERNATIVES_EXPIRED));
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook/start", 3L))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("RESERVATION-013"));
    }

    @Test
    void 다른_내용으로_다시_요청하면_409와_RESERVATION_012를_준다() throws Exception {
        given(reservationService.rebook(eq(3L), any()))
                .willThrow(new BusinessException(ReservationErrorCode.REBOOKING_CONFLICT));
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION-012"));
    }

    @Test
    void 취소_뒤_새_작성_없이_다른_내용을_보내면_409와_RESERVATION_015를_준다() throws Exception {
        given(reservationService.rebook(eq(3L), any()))
                .willThrow(new BusinessException(ReservationErrorCode.REBOOK_RESTART_REQUIRED));
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T20:00:00\",\"usedPoint\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION-015"));
    }

    @Test
    void 거절된_일시로_요청하면_400과_RESERVATION_014를_준다() throws Exception {
        given(reservationService.rebook(eq(3L), any()))
                .willThrow(new BusinessException(ReservationErrorCode.REJECTED_TIME));
        mockMvc.perform(post("/api/v1/reservations/{id}/rebook", 3L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservedAt\":\"2090-04-02T19:00:00\",\"usedPoint\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RESERVATION-014"));
    }
}
