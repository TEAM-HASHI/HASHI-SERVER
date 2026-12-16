package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.auth.ActorType;
import org.sopt.hashi.auth.CurrentActor;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.ImageReference;
import org.sopt.hashi.media.MediaImage;
import org.sopt.hashi.media.MediaImageRequest;
import org.sopt.hashi.media.MediaImageRole;
import org.sopt.hashi.media.MediaImageStatus;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.reservation.AdminReservationInfo;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.dto.DepositAccountResponse;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRebookEntryRepository;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationListResponse;
import org.sopt.hashi.restaurant.RestaurantDetailInfo;
import org.sopt.hashi.restaurant.RestaurantInfo;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.user.UserPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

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
    void 예약_목록은_페이지에_포함된_식당_이미지만_한번에_bulk_조회한다() {
        ReservationService service = createService();
        UUID firstAssetId = UUID.randomUUID();
        UUID secondAssetId = UUID.randomUUID();
        UUID lookaheadAssetId = UUID.randomUUID();
        Reservation first = standardReservation(101L, 10L);
        Reservation second = standardReservation(100L, 20L);
        Reservation lookahead = standardReservation(99L, 30L);
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findByUserIdOrderByIdDesc(eq(7L), any(Pageable.class)))
                .willReturn(List.of(first, second, lookahead));
        given(reservationRepository.countByUserId(7L)).willReturn(3L);
        given(restaurantPort.findSummaries(ArgumentMatchers.argThat(
                ids -> Set.copyOf(ids).equals(Set.of(10L, 20L)))))
                .willReturn(List.of(
                        restaurantInfo(10L, firstAssetId, "https://legacy/first.jpg"),
                        restaurantInfo(20L, secondAssetId, "https://legacy/second.jpg")
                ));
        MediaImage firstImage = readyImage(firstAssetId, "https://cdn/first.webp");
        MediaImage secondImage = readyImage(secondAssetId, "https://cdn/second.webp");
        given(mediaPort.findImages(any())).willReturn(Map.of(
                request(firstAssetId), firstImage,
                request(secondAssetId), secondImage
        ));

        ReservationListResponse response = service.getMyReservations(null, 2, null);

        assertThat(response.reservations()).hasSize(2);
        assertThat(response.hasNext()).isTrue();
        assertThat(response.nextCursor()).isEqualTo(100L);
        assertThat(response.reservations().getFirst().restaurantImageUrl())
                .isEqualTo("https://cdn/first.webp");
        assertThat(response.reservations().getFirst().restaurantThumbnailImage())
                .isEqualTo(firstImage);
        verify(mediaPort).findImages(ArgumentMatchers.argThat(
                requests -> Set.copyOf(requests).equals(Set.of(
                        request(firstAssetId), request(secondAssetId)))
                        && requests.stream().noneMatch(
                        request -> request.assetId().equals(lookaheadAssetId))));
    }

    @Test
    void 어디든_예약만_있으면_식당과_media를_조회하지_않는다() {
        ReservationService service = createService();
        Reservation anywhere = anywhereReservation(101L);
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findByUserIdOrderByIdDesc(eq(7L), any(Pageable.class)))
                .willReturn(List.of(anywhere));
        given(reservationRepository.countByUserId(7L)).willReturn(1L);

        ReservationListResponse response = service.getMyReservations(null, 10, null);

        assertThat(response.reservations()).singleElement()
                .satisfies(item -> {
                    assertThat(item.restaurantName()).isEqualTo("긴자 미등록 식당");
                    assertThat(item.restaurantAddress()).isEqualTo("도쿄도 주오구 긴자");
                    assertThat(item.restaurantImageUrl()).isNull();
                    assertThat(item.restaurantThumbnailImage()).isNull();
                });
        verifyNoInteractions(restaurantPort, mediaPort);
    }

    @Test
    void 어디든_예약의_200자_식당명과_과거_200자_초과_주소를_목록_상세_어드민_응답에서_자르지_않는다() {
        ReservationService service = createService();
        String name = "名".repeat(200);
        String legacyAddress = "住".repeat(255);
        Reservation anywhere = Reservation.anywhere(7L, "예약자", name, legacyAddress,
                LocalDateTime.of(2026, 9, 1, 18, 0), 1, 0, 0, null, 0L, Reservation.BASE_FEE);
        ReflectionTestUtils.setField(anywhere, "id", 101L);
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(anywhere));
        given(reservationRepository.findByUserIdOrderByIdDesc(eq(7L), any(Pageable.class)))
                .willReturn(List.of(anywhere));
        given(reservationRepository.countByUserId(7L)).willReturn(1L);
        given(reservationRepository.findAll(any(Pageable.class))).willReturn(new PageImpl<>(List.of(anywhere)));

        assertThat(service.getMyReservation(101L))
                .satisfies(detail -> {
                    assertThat(detail.restaurantName()).isEqualTo(name);
                    assertThat(detail.restaurantAddress()).isEqualTo(legacyAddress);
                });
        assertThat(service.getMyReservations(null, 10, null).reservations()).singleElement()
                .satisfies(item -> {
                    assertThat(item.restaurantName()).isEqualTo(name);
                    assertThat(item.restaurantAddress()).isEqualTo(legacyAddress);
                });
        assertThat(service.findPageByAdmin(null, 0, 10).getContent()).singleElement()
                .satisfies(info -> {
                    assertThat(info.restaurantName()).isEqualTo(name);
                    assertThat(info.restaurantAddress()).isEqualTo(legacyAddress);
                });
    }

    @Test
    void 예약_상세는_등록_식당의_지역과_음식_카테고리를_내려준다() {
        ReservationService service = createService();
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(standardReservation(101L, 10L)));
        given(restaurantPort.findDetailById(10L)).willReturn(Optional.of(new RestaurantDetailInfo(
                10L, "스시야", "寿司屋", "도쿄도 주오구", "도쿄", "교자", null, List.of(), null, null, null, 0L)));

        ReservationDetailResponse response = service.getMyReservation(101L);

        assertThat(response.restaurantArea()).isEqualTo("도쿄");
        assertThat(response.restaurantFoodCategory()).isEqualTo("교자");
    }

    @Test
    void 예약_상세는_어디든_예약이거나_식당을_찾지_못하면_지역과_음식_카테고리가_없다() {
        ReservationService service = createService();
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(anywhereReservation(101L)));
        given(reservationRepository.findById(102L)).willReturn(Optional.of(standardReservation(102L, 10L)));
        given(restaurantPort.findDetailById(10L)).willReturn(Optional.empty());

        assertThat(List.of(service.getMyReservation(101L), service.getMyReservation(102L)))
                .allSatisfy(response -> {
                    assertThat(response.restaurantArea()).isNull();
                    assertThat(response.restaurantFoodCategory()).isNull();
                });
    }

    @Test
    void 예약_상세의_PROCESSING_asset은_legacy_URL로_우회하지_않는다() {
        ReservationService service = createService();
        UUID assetId = UUID.randomUUID();
        Reservation reservation = standardReservation(101L, 10L);
        MediaImage processing = statusImage(assetId, MediaImageStatus.PROCESSING);
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(reservation));
        given(restaurantPort.findDetailById(10L)).willReturn(Optional.of(
                new RestaurantDetailInfo(
                        10L,
                        "스시야",
                        "寿司屋",
                        "도쿄",
                        null,
                        null,
                        new ImageReference(assetId, "https://legacy/original.jpg"),
                        List.of(),
                        null,
                        null,
                        null, 0L)));
        given(mediaPort.findImages(any())).willReturn(Map.of(request(assetId), processing));

        ReservationDetailResponse response = service.getMyReservation(101L);

        assertThat(response.restaurantImageUrl()).isNull();
        assertThat(response.restaurantThumbnailImage()).isEqualTo(processing);
        verify(mediaPort).findImages(ArgumentMatchers.argThat(
                requests -> List.copyOf(requests).equals(List.of(request(assetId)))));
    }

    @Test
    void 어드민_예약_조회는_media를_해석하지_않고_ImageReference를_전달한다() {
        ReservationService service = createService();
        UUID assetId = UUID.randomUUID();
        Reservation reservation = standardReservation(101L, 10L);
        ImageReference reference = new ImageReference(assetId, "https://legacy/original.jpg");
        given(reservationRepository.findAll(any(Pageable.class)))
                .willReturn(new PageImpl<>(List.of(reservation)));
        given(restaurantPort.findSummaries(Set.of(10L)))
                .willReturn(List.of(new RestaurantInfo(10L, "스시야", "도쿄", reference)));

        Page<AdminReservationInfo> response = service.findPageByAdmin(null, 0, 10);

        assertThat(response.getContent()).singleElement()
                .satisfies(info -> assertThat(info.restaurantImageReference()).isEqualTo(reference));
        verifyNoInteractions(mediaPort);
    }

    @Test
    void 탈퇴한_회원은_예약을_생성할_수_없고_식당_조회나_저장에_닿지_않는다() {
        ReservationService service = createService();
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(userPort.lockActiveUser(7L)).willReturn(false);

        assertThatThrownBy(() -> service.create(new CreateReservationRequest(
                "예약자", 10L, LocalDateTime.of(2030, 8, 1, 19, 0), 2, 0, 0, null, 0L, 4_000L)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.RESERVER_NOT_FOUND);

        verifyNoInteractions(restaurantPort, reservationRepository, pointPort);
    }

    @Test
    void 어드민_예약_상태_변경은_회원_판정을_거치지_않고_어드민_식별자로_기록한다() {
        ReservationService service = createService();
        Reservation reservation = anywhereReservation(101L);
        given(currentActorProvider.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 4L));
        given(reservationRepository.findForUpdate(101L)).willReturn(Optional.of(reservation));
        AdminReservationInfo waiting = service.changeStatusByAdmin(101L, ReservationStatus.AWAITING_PAYMENT);
        assertThat(waiting.paymentDeadline()).isEqualTo(waiting.paymentWaitStartedAt().plusSeconds(86_400));

        AdminReservationInfo info = service.changeStatusByAdmin(101L, ReservationStatus.CONFIRMED);

        assertThat(info.reservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(reservation.getReservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        verifyNoInteractions(currentUserProvider, restaurantPort, pointPort);
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = {"REQUESTED", "CONTACTING", "VISITED"})
    void 과거에_되살린_결제취소_예약을_다시_취소해도_포인트에_손대지_않는다(ReservationStatus legacyStatus) {
        ReservationService service = createService();
        Reservation booking = anywhereReservation(101L, 2000);
        ReflectionTestUtils.setField(booking, "reservationStatus", legacyStatus);
        ReflectionTestUtils.setField(booking, "paymentStatus", PaymentStatus.CANCELED);
        given(currentActorProvider.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 4L));
        given(reservationRepository.findForUpdate(101L)).willReturn(Optional.of(booking));

        assertThatThrownBy(() -> service.changeStatusByAdmin(101L, ReservationStatus.AWAITING_PAYMENT))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        service.changeStatusByAdmin(101L, ReservationStatus.CANCELED);
        service.changeStatusByAdmin(101L, ReservationStatus.CANCELED);
        assertThatThrownBy(() -> service.changeStatusByAdmin(101L, ReservationStatus.CONTACTING))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        verifyNoInteractions(pointPort);
    }

    @Test
    void 방문완료를_연락중으로_정정해도_입금_기한과_결제를_유지하고_취소시_환불하지_않는다() {
        ReservationService service = createService();
        Reservation booking = anywhereReservation(101L, 2000);
        given(currentActorProvider.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 4L));
        given(reservationRepository.findForUpdate(101L)).willReturn(Optional.of(booking));
        AdminReservationInfo waiting = service.changeStatusByAdmin(101L, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(101L, ReservationStatus.CONFIRMED);
        service.changeStatusByAdmin(101L, ReservationStatus.VISITED);

        AdminReservationInfo corrected = service.changeStatusByAdmin(101L, ReservationStatus.CONTACTING);
        assertThat(corrected.paymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(corrected.paymentDeadline()).isEqualTo(waiting.paymentDeadline());
        assertThatThrownBy(() -> service.changeStatusByAdmin(101L, ReservationStatus.AWAITING_PAYMENT))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        service.changeStatusByAdmin(101L, ReservationStatus.CANCELED);
        verifyNoInteractions(pointPort);
    }

    @Test
    void 인증_주체를_확인하지_못하면_예약_상태를_바꾸지_않는다() {
        ReservationService service = createService();
        given(currentActorProvider.currentActor())
                .willThrow(new BusinessException(CommonErrorCode.UNAUTHORIZED));

        assertThatThrownBy(() -> service.changeStatusByAdmin(101L, ReservationStatus.CONFIRMED))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", CommonErrorCode.UNAUTHORIZED);

        verifyNoInteractions(reservationRepository, pointPort);
    }

    @Test
    void 입금_대기_중인_본인_예약_상세에는_입금_계좌를_내려준다() {
        ReservationService service = createService();
        Reservation reservation = standardReservation(101L, 10L);
        reservation.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, Instant.parse("2026-12-14T03:00:00Z"));
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(reservation));

        ReservationDetailResponse response = service.getMyReservation(101L);

        assertThat(response.reservationStatus()).isEqualTo(ReservationStatus.AWAITING_PAYMENT);
        assertThat(response.depositAccount())
                .isEqualTo(new DepositAccountResponse("테스트은행", "000-0000-0000-00", "테스트예금주"));
    }

    @Test
    void 입금_대기가_아닌_예약_상세에는_입금_계좌가_없다() {
        ReservationService service = createService();
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(standardReservation(101L, 10L)));

        assertThat(service.getMyReservation(101L).depositAccount()).isNull();
    }

    @Test
    void 다른_회원의_예약_상세는_입금_대기_중이어도_찾을_수_없다() {
        ReservationService service = createService();
        Reservation reservation = standardReservation(101L, 10L);
        reservation.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, Instant.parse("2026-12-14T03:00:00Z"));
        given(currentUserProvider.currentUserId()).willReturn(8L);
        given(reservationRepository.findById(101L)).willReturn(Optional.of(reservation));

        assertThatThrownBy(() -> service.getMyReservation(101L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
    }

    @Test
    void 심사_저장소가_없어도_실제_예약이나_포인트_처리로_넘어가지_않는다() {
        var service = createService();
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(currentUserProvider.isStoreReview()).willReturn(true);
        given(restaurantPort.existsById(101L)).willReturn(true);
        var request = new CreateReservationRequest("테스트", 101L, LocalDateTime.now().plusDays(7),
                2, 0, 0, null, 100L, 3900L);
        assertThatThrownBy(() -> service.create(request))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REVIEW_UNAVAILABLE);
        assertThatThrownBy(() -> service.cancel(1L))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REVIEW_UNAVAILABLE);
        verifyNoInteractions(reservationRepository, userPort, pointPort, eventPublisher);
    }

    private ReservationService createService() {
        return new ReservationService(
                reservationRepository,
                rebookEntryRepository,
                restaurantPort,
                mediaPort,
                pointPort,
                userPort,
                currentUserProvider,
                currentActorProvider,
                eventPublisher, Clock.systemUTC(),
                new DepositAccountProperties("테스트은행", "000-0000-0000-00", "테스트예금주"), Optional.empty());
    }

    private Reservation standardReservation(Long id, Long restaurantId) {
        Reservation reservation = Reservation.standard(
                7L,
                "예약자",
                restaurantId,
                LocalDateTime.of(2026, 9, 1, 18, 0),
                2,
                0,
                0,
                null,
                0L,
                4_000L);
        ReflectionTestUtils.setField(reservation, "id", id);
        return reservation;
    }

    private Reservation anywhereReservation(Long id) {
        return anywhereReservation(id, 0);
    }

    private Reservation anywhereReservation(Long id, long usedPoint) {
        Reservation reservation = Reservation.anywhere(
                7L,
                "예약자",
                "긴자 미등록 식당",
                "도쿄도 주오구 긴자",
                LocalDateTime.of(2026, 9, 1, 18, 0),
                2,
                0,
                0,
                null,
                usedPoint,
                Reservation.BASE_FEE - usedPoint);
        ReflectionTestUtils.setField(reservation, "id", id);
        return reservation;
    }

    private RestaurantInfo restaurantInfo(Long id, UUID assetId, String legacyUrl) {
        return new RestaurantInfo(
                id,
                "식당 " + id,
                "도쿄",
                new ImageReference(assetId, legacyUrl));
    }

    private MediaImageRequest request(UUID assetId) {
        return new MediaImageRequest(assetId, MediaImageRole.RESTAURANT_THUMBNAIL);
    }

    private MediaImage readyImage(UUID assetId, String url) {
        MediaImage.Source source = new MediaImage.Source(url, 192, 192, "image/webp");
        return new MediaImage(
                assetId,
                MediaImageRole.RESTAURANT_THUMBNAIL,
                MediaImageStatus.READY,
                source,
                List.of(new MediaImage.SourceSet(
                        "image/webp",
                        List.of(new MediaImage.Candidate(url, 192, 192)))));
    }

    private MediaImage statusImage(UUID assetId, MediaImageStatus status) {
        return new MediaImage(
                assetId,
                MediaImageRole.RESTAURANT_THUMBNAIL,
                status,
                null,
                List.of());
    }
}
