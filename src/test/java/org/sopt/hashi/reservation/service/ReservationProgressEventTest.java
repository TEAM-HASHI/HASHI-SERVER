package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.auth.ActorType;
import org.sopt.hashi.auth.CurrentActor;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.point.PointSourceType;
import org.sopt.hashi.reservation.AdminReservationInfo;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.sopt.hashi.reservation.ReservationProgressEvent.Step;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRebookEntryRepository;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.RebookReservationRequest;
import org.sopt.hashi.restaurant.RestaurantInfo;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** 예약 서비스가 예약자에게 알릴 진행 단계에서만 {@link ReservationProgressEvent}를 발행하는지 검증한다. */
@ExtendWith(MockitoExtension.class)
class ReservationProgressEventTest {

    private static final Long USER_ID = 7L;
    private static final Long RESERVATION_ID = 101L;
    private static final Instant NOW = Instant.parse("2026-12-03T05:00:00Z");
    private static final LocalDateTime VISIT_AT = LocalDateTime.of(2027, 1, 10, 18, 0);

    @Mock
    private ReservationRepository reservationRepository;
    @Mock
    private ReservationRebookEntryRepository rebookEntryRepository;
    @Mock
    private RestaurantPort restaurantPort;
    @Mock
    private MediaPort mediaPort;
    @Mock
    private PointPort pointPort;
    @Mock
    private UserPort userPort;
    @Mock
    private CurrentUserProvider currentUserProvider;
    @Mock
    private CurrentActorProvider currentActorProvider;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void 예약을_만들면_요청_접수_단계를_발행한다() {
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(userPort.lockActiveUser(USER_ID)).willReturn(true);
        given(reservationRepository.save(any(Reservation.class))).willAnswer(invocation -> {
            Reservation saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", RESERVATION_ID);
            return saved;
        });

        serviceAt(NOW).createAnywhere(new CreateAnywhereReservationRequest(
                "예약자", "긴자 미등록 식당", "도쿄도 주오구 긴자", VISIT_AT, 2, 0, 0, null, 0L, 4_000L));

        assertThat(progressEvents()).containsExactly(new ReservationProgressEvent(
                RESERVATION_ID, USER_ID, Step.REQUESTED, "긴자 미등록 식당", VISIT_AT, null, 0L));
    }

    @Test
    void 실패한_예약과_같은_식당에_다시_요청하면_재요청_단계를_발행한다() {
        Reservation original = anywhere(0L);
        ReflectionTestUtils.setField(original, "reservationStatus", ReservationStatus.FAILED);
        ReflectionTestUtils.setField(original, "failedAt", NOW.minusSeconds(60));
        LocalDateTime newTime = VISIT_AT.plusMinutes(30);
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(userPort.lockActiveUser(USER_ID)).willReturn(true);
        given(reservationRepository.findOwnedForUpdate(RESERVATION_ID, USER_ID)).willReturn(Optional.of(original));
        given(reservationRepository.findActiveRebook(RESERVATION_ID)).willReturn(Optional.empty());
        given(reservationRepository.save(any(Reservation.class))).willAnswer(invocation -> {
            Reservation saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 202L);
            return saved;
        });

        serviceAt(NOW).rebook(RESERVATION_ID, new RebookReservationRequest(newTime, 0L));

        assertThat(progressEvents()).containsExactly(new ReservationProgressEvent(
                202L, USER_ID, Step.REREQUESTED, "긴자 미등록 식당", newTime, null, 0L));
    }

    @Test
    void 어드민이_예약을_진행시키면_연락_중_입금_안내_확정_단계를_차례로_발행한다() {
        Reservation reservation = stubAdminTarget(anywhere(0L));
        ReservationService service = serviceAt(NOW);

        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONTACTING);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);

        Instant deadline = NOW.plus(Duration.ofDays(1));
        assertThat(reservation.getPaymentDeadline()).isEqualTo(deadline);
        assertThat(progressEvents()).containsExactly(
                event(Step.CONTACTING, null, 0L),
                event(Step.PAYMENT_REQUESTED, deadline, 0L),
                event(Step.CONFIRMED, deadline, 0L));
    }

    @Test
    void 같은_상태로_바꾸거나_입금된_예약을_정정하는_변경은_발행하지_않는다() {
        stubAdminTarget(anywhere(0L));
        ReservationService service = serviceAt(NOW);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);

        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONTACTING);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.VISITED);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);

        assertThat(progressEvents()).extracting(ReservationProgressEvent::step)
                .containsExactly(Step.PAYMENT_REQUESTED, Step.CONFIRMED);
    }

    @Test
    void 포인트만으로_결제한_예약은_입금_안내_없이_확정_단계를_발행한다() {
        stubAdminTarget(anywhere(Reservation.BASE_FEE));

        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);

        assertThat(progressEvents()).containsExactly(event(Step.CONFIRMED, null, 0L));
    }

    @Test
    void 등록_식당_예약은_식당명을_조회해_싣고_식당이_없으면_대체값을_싣는다() {
        Reservation reservation = Reservation.standard(USER_ID, "예약자", 10L, VISIT_AT, 2, 0, 0, null, 0L, 4_000L);
        ReflectionTestUtils.setField(reservation, "id", RESERVATION_ID);
        stubAdminTarget(reservation);
        given(restaurantPort.findSummaryById(10L))
                .willReturn(Optional.of(new RestaurantInfo(10L, "하시 스시", "도쿄", ImageReference.legacy(null))))
                .willReturn(Optional.empty());
        ReservationService service = serviceAt(NOW);

        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONTACTING);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);

        assertThat(progressEvents()).extracting(ReservationProgressEvent::restaurantName)
                .containsExactly("하시 스시", "알 수 없는 식당");
    }

    @Test
    void 예약자가_취소하면_사용자_취소_단계에_되돌린_포인트를_싣는다() {
        Reservation reservation = anywhere(1_500L);
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(reservationRepository.findOwnedForUpdate(RESERVATION_ID, USER_ID)).willReturn(Optional.of(reservation));
        given(pointPort.isRestored(PointSourceType.RESERVATION, RESERVATION_ID)).willReturn(false);

        serviceAt(NOW).cancel(RESERVATION_ID);

        verify(pointPort).restore(USER_ID, PointSourceType.RESERVATION, RESERVATION_ID);
        assertThat(progressEvents()).containsExactly(event(Step.CANCELED_BY_USER, null, 1_500L));
    }

    @Test
    void 확정된_예약을_취소하면_포인트를_되돌리지_않아_되돌린_포인트가_0이다() {
        Reservation reservation = stubAdminTarget(anywhere(1_500L));
        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(reservationRepository.findOwnedForUpdate(RESERVATION_ID, USER_ID)).willReturn(Optional.of(reservation));

        serviceAt(NOW).cancel(RESERVATION_ID);

        assertThat(progressEvents()).last().isEqualTo(
                event(Step.CANCELED_BY_USER, NOW.plus(Duration.ofDays(1)), 0L));
    }

    @Test
    void 어드민이_실패_처리하면_실패_단계에_되돌린_포인트를_싣는다() {
        stubAdminTarget(anywhere(4_000L));
        given(pointPort.isRestored(PointSourceType.RESERVATION, RESERVATION_ID)).willReturn(false);

        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.FAILED);

        assertThat(progressEvents()).containsExactly(event(Step.FAILED, null, 4_000L));
    }

    @Test
    void 대안으로_제시받은_식당에_예약하면_실패한_예약에_연결하고_요청_접수_단계를_발행한다() {
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(userPort.lockActiveUser(USER_ID)).willReturn(true);
        given(restaurantPort.existsById(10L)).willReturn(true);
        given(reservationRepository.findAlternativeSourceIds(USER_ID, 10L, NOW.minus(Duration.ofHours(24)),
                PageRequest.of(0, 1)))
                .willReturn(List.of(55L));
        given(reservationRepository.save(any(Reservation.class))).willAnswer(invocation -> {
            Reservation saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", RESERVATION_ID);
            return saved;
        });

        serviceAt(NOW).create(new CreateReservationRequest(
                "예약자", 10L, VISIT_AT, 2, 0, 0, null, 0L, 4_000L));

        ArgumentCaptor<Reservation> saved = ArgumentCaptor.forClass(Reservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getAlternativeSourceReservationId()).isEqualTo(55L);
        assertThat(progressEvents()).extracting(ReservationProgressEvent::step).containsExactly(Step.REQUESTED);
    }

    @Test
    void 대안을_제시받지_않은_식당에_예약하면_실패한_예약에_연결하지_않는다() {
        given(currentUserProvider.currentUserId()).willReturn(USER_ID);
        given(userPort.lockActiveUser(USER_ID)).willReturn(true);
        given(restaurantPort.existsById(10L)).willReturn(true);
        given(reservationRepository.save(any(Reservation.class))).willAnswer(invocation -> {
            Reservation saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", RESERVATION_ID);
            return saved;
        });

        serviceAt(NOW).create(new CreateReservationRequest(
                "예약자", 10L, VISIT_AT, 2, 0, 0, null, 0L, 4_000L));

        ArgumentCaptor<Reservation> saved = ArgumentCaptor.forClass(Reservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().bookedFromAlternative()).isFalse();
    }

    @Test
    void 대안으로_제시받은_식당의_예약이_실패하면_대안_식당_실패_단계를_발행한다() {
        Reservation booking = anywhere(4_000L);
        booking.linkAlternativeSource(55L);
        stubAdminTarget(booking);
        given(pointPort.isRestored(PointSourceType.RESERVATION, RESERVATION_ID)).willReturn(false);

        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.FAILED);

        assertThat(progressEvents()).containsExactly(event(Step.ALTERNATIVE_FAILED, null, 4_000L));
    }

    @Test
    void 대안으로_제시받은_식당의_예약에_대안을_다시_제시하며_실패_처리하면_일반_실패_단계를_발행한다() {
        Reservation booking = anywhere(0L);
        booking.linkAlternativeSource(55L);
        stubAdminTarget(booking);

        given(restaurantPort.countActiveByIds(List.of(9L))).willReturn(1L);

        serviceAt(NOW).setAlternativesByAdmin(RESERVATION_ID, List.of(9L));

        assertThat(progressEvents()).containsExactly(event(Step.FAILED, null, 0L));
    }

    @Test
    void 대안을_등록하며_실패_처리하면_실패_단계를_한_번만_발행한다() {
        stubAdminTarget(anywhere(0L));
        ReservationService service = serviceAt(NOW);
        given(restaurantPort.countActiveByIds(List.of(9L))).willReturn(1L);

        service.setAlternativesByAdmin(RESERVATION_ID, List.of(9L));
        service.setAlternativesByAdmin(RESERVATION_ID, List.of());

        assertThat(progressEvents()).containsExactly(event(Step.FAILED, null, 0L));
    }

    @Test
    void 입금_기한_전의_어드민_취소는_식당_사정으로_기한이_지난_뒤의_취소는_기한_경과로_발행한다() {
        stubAdminTarget(anywhere(0L));
        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        Instant deadline = NOW.plus(Duration.ofDays(1));

        serviceAt(deadline.minusSeconds(1)).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CANCELED);

        assertThat(progressEvents()).last().isEqualTo(event(Step.CANCELED_BY_RESTAURANT, deadline, 0L));

        Reservation expired = stubAdminTarget(anywhere(0L));
        serviceAt(NOW).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        serviceAt(deadline).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CANCELED);

        assertThat(expired.getReservationStatus()).isEqualTo(ReservationStatus.CANCELED);
        assertThat(progressEvents()).last().isEqualTo(event(Step.PAYMENT_EXPIRED, deadline, 0L));
    }

    @Test
    void 확정된_예약을_어드민이_취소하면_식당_사정_취소로_발행한다() {
        stubAdminTarget(anywhere(0L));
        ReservationService service = serviceAt(NOW);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);

        serviceAt(NOW.plus(Duration.ofDays(3))).changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CANCELED);

        assertThat(progressEvents()).last().extracting(ReservationProgressEvent::step)
                .isEqualTo(Step.CANCELED_BY_RESTAURANT);
    }

    @Test
    void 어드민이_환불_완료_처리하면_금액과_시각을_기록하고_입력한_금액으로_환불_완료_단계를_발행한다() {
        Reservation reservation = stubAdminTarget(anywhere(1_000L));
        ReservationService service = serviceAt(NOW);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CONFIRMED);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CANCELED);
        Instant refundedAt = NOW.plus(Duration.ofDays(2));

        AdminReservationInfo info = serviceAt(refundedAt).completeRefundByAdmin(RESERVATION_ID, 2_500L);

        assertThat(reservation.getRefundedAmount()).isEqualByComparingTo("2500");
        assertThat(reservation.getRefundedAt()).isEqualTo(refundedAt);
        assertThat(info.refundedAmount()).isEqualByComparingTo("2500");
        assertThat(info.refundedAt()).isEqualTo(refundedAt);
        assertThat(progressEvents()).last().isEqualTo(new ReservationProgressEvent(
                RESERVATION_ID, USER_ID, Step.REFUND_COMPLETED, "긴자 미등록 식당", VISIT_AT,
                NOW.plus(Duration.ofDays(1)), 0L, 2_500L));
    }

    @Test
    void 환불_완료_처리가_거부되면_환불_완료_단계를_발행하지_않는다() {
        Reservation reservation = stubAdminTarget(anywhere(0L));
        ReservationService service = serviceAt(NOW);

        // 취소되지 않은 예약
        assertThatThrownBy(() -> service.completeRefundByAdmin(RESERVATION_ID, 4_000L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.REFUND_NOT_ALLOWED));
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(RESERVATION_ID, ReservationStatus.CANCELED);
        // 수수료보다 큰 금액
        assertThatThrownBy(() -> service.completeRefundByAdmin(RESERVATION_ID, 4_001L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.INVALID_REFUND_AMOUNT));
        assertThat(reservation.getRefundedAt()).isNull();
        assertThat(progressEvents()).extracting(ReservationProgressEvent::step)
                .doesNotContain(Step.REFUND_COMPLETED);

        service.completeRefundByAdmin(RESERVATION_ID, 4_000L);
        // 이미 처리한 예약
        assertThatThrownBy(() -> service.completeRefundByAdmin(RESERVATION_ID, 4_000L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.ALREADY_REFUNDED));
        assertThat(progressEvents()).extracting(ReservationProgressEvent::step)
                .containsOnlyOnce(Step.REFUND_COMPLETED);
    }

    @Test
    void 없는_예약은_환불_완료_처리할_수_없다() {
        given(currentActorProvider.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 4L));
        given(reservationRepository.findForUpdate(RESERVATION_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> serviceAt(NOW).completeRefundByAdmin(RESERVATION_ID, 4_000L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.NOT_FOUND));
        assertThat(progressEvents()).isEmpty();
    }

    @Test
    void 환불_금액이_없는_이전_형식의_이벤트도_읽을_수_있다() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        ReservationProgressEvent refund = new ReservationProgressEvent(RESERVATION_ID, USER_ID,
                Step.REFUND_COMPLETED, "긴자 미등록 식당", VISIT_AT, NOW, 0L, 2_500L);

        assertThat(mapper.readValue(mapper.writeValueAsString(refund), ReservationProgressEvent.class))
                .isEqualTo(refund);
        // 이 필드가 생기기 전에 저장된 미완료 publication
        String before = """
                {"reservationId":101,"userId":7,"step":"CANCELED_BY_USER","restaurantName":"긴자 미등록 식당",
                 "reservedAt":"2027-01-10T18:00:00","paymentDeadline":null,"returnedPoint":1500}""";
        assertThat(mapper.readValue(before, ReservationProgressEvent.class))
                .isEqualTo(event(Step.CANCELED_BY_USER, null, 1_500L));
    }

    private Reservation stubAdminTarget(Reservation reservation) {
        given(currentActorProvider.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 4L));
        given(reservationRepository.findForUpdate(RESERVATION_ID)).willReturn(Optional.of(reservation));
        return reservation;
    }

    private ReservationService serviceAt(Instant now) {
        return new ReservationService(reservationRepository, rebookEntryRepository, restaurantPort, mediaPort,
                pointPort, userPort,
                currentUserProvider, currentActorProvider, eventPublisher, Clock.fixed(now, ZoneOffset.UTC),
                new DepositAccountProperties(null, null, null), java.util.Optional.empty());
    }

    private Reservation anywhere(long usedPoint) {
        Reservation reservation = Reservation.anywhere(USER_ID, "예약자", "긴자 미등록 식당", "도쿄도 주오구 긴자",
                VISIT_AT, 2, 0, 0, null, usedPoint, Reservation.BASE_FEE - usedPoint);
        ReflectionTestUtils.setField(reservation, "id", RESERVATION_ID);
        return reservation;
    }

    private static ReservationProgressEvent event(Step step, Instant paymentDeadline, long returnedPoint) {
        return new ReservationProgressEvent(RESERVATION_ID, USER_ID, step, "긴자 미등록 식당", VISIT_AT,
                paymentDeadline, returnedPoint);
    }

    private List<ReservationProgressEvent> progressEvents() {
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, atLeast(0)).publishEvent(events.capture());
        return events.getAllValues().stream()
                .filter(ReservationProgressEvent.class::isInstance)
                .map(ReservationProgressEvent.class::cast)
                .toList();
    }
}
