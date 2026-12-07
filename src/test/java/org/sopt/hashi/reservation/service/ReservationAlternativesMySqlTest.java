package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.ActorType;
import org.sopt.hashi.auth.CurrentActor;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.point.PointSourceType;
import org.sopt.hashi.point.code.PointErrorCode;
import org.sopt.hashi.point.service.PointService;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRebookEntryRepository;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.reservation.dto.CreateReservationRequest;
import org.sopt.hashi.reservation.dto.RebookReservationRequest;
import org.sopt.hashi.reservation.dto.RebookStartResponse;
import org.sopt.hashi.restaurant.RestaurantDetailInfo;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.UserPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 예약 실패 후 재요청(같은 식당 재요청·대안 식당·24시간 유효기간)을 실제 MySQL 스키마와 잠금으로 검증한다. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({ReservationService.class, ReservationAlternativesMySqlTest.TestConfig.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReservationAlternativesMySqlTest {

    private static final Instant START = Instant.parse("2026-12-05T00:00:00Z");
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");

    @TestConfiguration
    @ComponentScan(basePackageClasses = PointService.class)
    static class TestConfig {
        @Bean("japanClock")
        MutableClock japanClock() {
            return new MutableClock(new AtomicReference<>(START), JAPAN);
        }
    }

    @Container @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    private static final LocalDateTime SIX = LocalDateTime.of(2090, 4, 2, 18, 0);
    private static final LocalDateTime SEVEN = SIX.plusHours(1);
    @Autowired ReservationService service;
    @Autowired ReservationRepository reservations;
    @Autowired ReservationRebookEntryRepository entries;
    @Autowired PointPort points;
    @Autowired MutableClock clock;
    @MockitoBean UserPort users;
    @MockitoBean RestaurantPort restaurants;
    @MockitoBean CurrentUserProvider currentUser;
    @MockitoBean CurrentActorProvider actor;
    @MockitoBean MediaPort media;

    private RestaurantDetailInfo alternativeRestaurant(Long id) {
        RestaurantDetailInfo restaurant = mock(RestaurantDetailInfo.class);
        given(restaurant.id()).willReturn(id);
        given(restaurant.name()).willReturn("대안 식당");
        given(restaurant.area()).willReturn("긴자");
        given(restaurant.foodCategory()).willReturn("교자");
        given(restaurant.imageUrls()).willReturn(List.of("photo"));
        given(restaurant.rating()).willReturn(new BigDecimal("4.8"));
        return restaurant;
    }

    @BeforeEach
    void setUp() {
        clock.set(START);
        given(actor.currentActor()).willReturn(new CurrentActor(ActorType.ADMIN, 1L));
        given(users.lockActiveUser(any())).willReturn(true);
    }

    private long anywhere(long user, LocalDateTime at, long usedPoint) {
        return reservations.saveAndFlush(Reservation.anywhere(user, "예약자", "이자카야", "도쿄",
                at, 2, 1, 1, "창가", usedPoint, Reservation.BASE_FEE - usedPoint)).getId();
    }

    private static RebookReservationRequest full(LocalDateTime at, long usedPoint, String name, String note) {
        return new RebookReservationRequest(at, usedPoint, Reservation.BASE_FEE - usedPoint, name, 3, 0, 1, note);
    }

    @Test
    void 실패_복원과_재요청_차감은_재전송과_동시_요청에도_한번이다() throws Exception {
        long user = 1001L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 2000);
        points.earn(user, 2000, "가입", PointSourceType.USER, user);
        points.use(user, 2000, "기존 예약", PointSourceType.RESERVATION, id);
        service.setAlternativesByAdmin(id, List.of());
        service.setAlternativesByAdmin(id, List.of());
        assertThat(points.getBalance(user)).isEqualTo(2000);
        var shown = service.getMyAlternatives(id);
        assertThat(shown.alternatives().times()).isEmpty();
        assertThat(shown.alternatives().restaurants()).isEmpty();
        assertThat(shown.expired()).isFalse();
        assertThat(shown.failedAt()).isEqualTo(START);
        assertThat(shown.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(shown.rejectedTimes()).containsExactly(SIX);
        assertThat(shown.rebookStartedAt()).isNull();

        points.use(user, 1500, "다른 예약", PointSourceType.RESERVATION, id + 10000);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 2000, "새 예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", PointErrorCode.INSUFFICIENT_BALANCE);
        assertThat(reservations.existsByOriginalReservationId(id)).isFalse();
        assertThat(points.getBalance(user)).isEqualTo(500);

        var start = new CyclicBarrier(2);
        Callable<Long> request = () -> {
            start.await(10, TimeUnit.SECONDS);
            return service.rebook(id, full(SEVEN, 500, "새 예약자", null)).reservationId();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertThat(points.getBalance(user)).isZero();
        var child = reservations.findActiveRebook(id).orElseThrow();
        assertThat(child.getUsedPoint()).isEqualTo(500);
        assertThat(child.getAmount()).isEqualByComparingTo("3500");
        assertThat(child.getReservedAt()).isEqualTo(SEVEN);
        assertThat(child.getReserverName()).isEqualTo("새 예약자");
        assertThat(child.getRequestNote()).isNull();
        assertThat(child.getRestaurantName()).isEqualTo("이자카야");
        assertThat(child.getRestaurantAddress()).isEqualTo("도쿄");
        assertThat(List.of(child.getAdultCount(), child.getTeenCount(), child.getChildCount()))
                .containsExactly(3, 0, 1);
        Reservation original = reservations.findById(id).orElseThrow();
        assertThat(original.getPaymentStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(original.getReservationStatus()).isEqualTo(ReservationStatus.FAILED);
        assertThat(service.getMyAlternatives(id).alternatives().rebookedReservationId()).isEqualTo(child.getId());
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "새 예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 500, "새 예약자", "다른 요청")))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        // 같은 내용이라도 금액을 조작한 재전송은 성공 응답을 받지 못한다
        assertThatThrownBy(() -> service.rebook(id,
                new RebookReservationRequest(SEVEN, 500L, 4000L, "새 예약자", 3, 0, 1, null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.AMOUNT_MISMATCH);
        // 이름 앞뒤 공백과 빈 요청사항은 같은 요청으로 본다
        assertThat(service.rebook(id, full(SEVEN, 500, " 새 예약자 ", "  ")).reservationId()).isEqualTo(child.getId());
        // 저장 정밀도(마이크로초)보다 세밀한 시각으로 재전송해도 같은 요청으로 본다
        assertThat(service.rebook(id, full(SEVEN.plusNanos(1), 500, "새 예약자", null)).reservationId())
                .isEqualTo(child.getId());
        assertThat(points.getBalance(user)).isZero();
    }

    @Test
    void 이전_버전_요청은_실패한_예약의_예약자명_인원_요청사항을_그대로_쓴다() {
        long user = 1005L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 0);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);

        var created = service.rebook(id, new RebookReservationRequest(SEVEN, 0L));
        var child = reservations.findById(created.reservationId()).orElseThrow();
        assertThat(child.getReserverName()).isEqualTo("예약자");
        assertThat(child.getRequestNote()).isEqualTo("창가");
        assertThat(List.of(child.getAdultCount(), child.getTeenCount(), child.getChildCount()))
                .containsExactly(2, 1, 1);
        assertThat(child.getOriginalReservationId()).isEqualTo(id);
        assertThat(service.rebook(id, new RebookReservationRequest(SEVEN, 0L)).reservationId())
                .isEqualTo(created.reservationId());
    }

    @Test
    void 반복_실패해도_다시_요청할_수_있고_같은_흐름에서_거절된_날짜와_시간만_막는다() {
        long user = 1006L;
        given(currentUser.currentUserId()).willReturn(user);
        points.earn(user, 3000, "가입", PointSourceType.USER, user);
        long first = anywhere(user, SIX, 0);
        service.setAlternativesByAdmin(first, List.of());
        assertThatThrownBy(() -> service.rebook(first, full(SIX, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REJECTED_TIME);

        long second = service.rebook(first, full(SEVEN, 1000, "예약자", null)).reservationId();
        assertThat(points.getBalance(user)).isEqualTo(2000);
        clock.advance(Duration.ofHours(30));   // 첫 실패의 유효기간이 지난 뒤 두 번째 요청도 실패
        service.setAlternativesByAdmin(second, List.of());
        assertThat(points.getBalance(user)).isEqualTo(3000);
        service.setAlternativesByAdmin(second, List.of());
        assertThat(points.getBalance(user)).isEqualTo(3000);

        var shown = service.getMyAlternatives(second);
        assertThat(shown.expired()).isFalse();
        assertThat(shown.rejectedTimes()).containsExactly(SIX, SEVEN);
        assertThat(service.startRebook(second).rejectedTimes()).containsExactly(SIX, SEVEN);
        for (LocalDateTime rejected : List.of(SIX, SEVEN, SIX.plusSeconds(30), SEVEN.plusNanos(1000))) {
            assertThatThrownBy(() -> service.rebook(second, full(rejected, 0, "예약자", null)))
                    .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REJECTED_TIME);
        }
        LocalDateTime sameTimeNextDay = SIX.plusDays(1);
        long third = service.rebook(second, full(sameTimeNextDay, 3000, "예약자", null)).reservationId();
        assertThat(points.getBalance(user)).isZero();
        assertThat(reservations.findById(third).orElseThrow().getOriginalReservationId()).isEqualTo(second);
        assertThat(reservations.findById(first).orElseThrow().getReservationStatus()).isEqualTo(ReservationStatus.FAILED);
        assertThat(reservations.findById(second).orElseThrow().getReservationStatus()).isEqualTo(ReservationStatus.FAILED);
        // 실패한 재요청과 같은 내용을 오래된 실패 예약에서 다시 보내면 실패한 예약을 성공으로 돌려주지 않는다
        assertThatThrownBy(() -> service.rebook(first, full(SEVEN, 1000, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        // 오래된 실패 예약에서 다른 조건으로 다시 요청하면 이미 접수된 재요청과 충돌한다
        assertThatThrownBy(() -> service.rebook(first, full(SIX.plusDays(2), 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
    }

    @Test
    void 실패_처리_후_24시간이_지나면_만료되고_작성을_시작하지_않은_요청은_거절한다() {
        long user = 1007L;
        given(currentUser.currentUserId()).willReturn(user);
        points.earn(user, 1000, "가입", PointSourceType.USER, user);
        long id = anywhere(user, SIX, 1000);
        points.use(user, 1000, "기존 예약", PointSourceType.RESERVATION, id);
        var ids = List.of(5L);
        given(restaurants.countActiveByIds(ids)).willReturn(1L);
        given(restaurants.findActiveDetails(any())).willAnswer(call ->
                call.<List<Long>>getArgument(0).stream().map(this::alternativeRestaurant).toList());
        service.setAlternativesByAdmin(id, ids);
        assertThat(points.getBalance(user)).isEqualTo(1000);

        clock.advance(Duration.ofHours(24).minusNanos(1000));
        var justBefore = service.getMyAlternatives(id);
        assertThat(justBefore.expired()).isFalse();
        assertThat(justBefore.alternatives().restaurants()).hasSize(1);

        clock.advance(Duration.ofNanos(1000));   // 정각 = 만료
        var expired = service.getMyAlternatives(id);
        assertThat(expired.expired()).isTrue();
        assertThat(expired.alternatives().restaurants()).isEmpty();
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThat(entries.existsById(id)).isFalse();
        assertThat(reservations.existsByOriginalReservationId(id)).isFalse();
        Reservation original = reservations.findById(id).orElseThrow();
        assertThat(original.getReservationStatus()).isEqualTo(ReservationStatus.FAILED);
        assertThat(points.getBalance(user)).isEqualTo(1000);
    }

    @Test
    void 유효기간_안에_작성을_시작했으면_만료_뒤에도_제출할_수_있다() throws Exception {
        long user = 1008L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 0);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);
        clock.advance(Duration.ofHours(23).plusMinutes(59));
        assertThat(service.getMyAlternatives(id).rebookStartedAt()).isNull();   // 열람만으로는 시작이 아니다
        assertThat(entries.existsById(id)).isFalse();

        var start = new CyclicBarrier(2);
        Callable<RebookStartResponse> request = () -> {
            start.await(10, TimeUnit.SECONDS);
            return service.startRebook(id);
        };
        var pool = Executors.newFixedThreadPool(2);
        RebookStartResponse first;
        try {
            var a = pool.submit(request);
            var b = pool.submit(request);
            first = a.get(15, TimeUnit.SECONDS);
            var second = b.get(15, TimeUnit.SECONDS);
            assertThat(second.startedAt()).isEqualTo(first.startedAt());
            assertThat(second.rebookToken()).isEqualTo(first.rebookToken());
        } finally {
            pool.shutdownNow();
        }
        Instant startedAt = first.startedAt();
        String token = first.rebookToken();
        assertThat(startedAt).isEqualTo(clock.instant());
        assertThat(token).hasSize(36);
        var started = service.startRebook(id);
        assertThat(started.rebookToken()).isEqualTo(token);
        assertThat(started.reservation().reserverName()).isEqualTo("예약자");
        assertThat(started.reservation().requestNote()).isEqualTo("창가");
        assertThat(started.reservation().reservedAt()).isEqualTo(SIX);
        assertThat(started.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));

        clock.advance(Duration.ofDays(2));
        // 만료 뒤 새 진입은 예전 시작 기록이 있어도 거절하고, 증명을 다시 내주지 않는다
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        var shown = service.getMyAlternatives(id);
        assertThat(shown.expired()).isTrue();
        assertThat(shown.rebookStartedAt()).isEqualTo(startedAt);
        // 증명 없이, 또는 다른 증명으로는 제출할 수 없다
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", "창가")))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThatThrownBy(() -> service.rebook(id, proven(full(SEVEN, 0, "예약자", "창가"), UUID.randomUUID().toString())))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        // 다른 회원은 증명을 알아도 그 실패 예약을 찾을 수 없다
        given(currentUser.currentUserId()).willReturn(user + 100);
        assertThatThrownBy(() -> service.rebook(id, proven(full(SEVEN, 0, "예약자", "창가"), token)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
        given(currentUser.currentUserId()).willReturn(user);
        assertThat(reservations.existsByOriginalReservationId(id)).isFalse();

        // 유효기간 안에 받은 증명을 가진 작성 화면은 만료 뒤에도 제출하고, 같은 내용의 재전송은 같은 예약을 받는다
        long child = service.rebook(id, proven(full(SEVEN, 0, "예약자", "창가"), token)).reservationId();
        assertThat(service.rebook(id, proven(full(SEVEN, 0, "예약자", "창가"), token)).reservationId()).isEqualTo(child);
        assertThat(service.rebook(id, full(SEVEN, 0, "예약자", "창가")).reservationId()).isEqualTo(child);
        var afterSubmit = service.startRebook(id);
        assertThat(afterSubmit.rebookedReservationId()).isEqualTo(child);
        assertThat(afterSubmit.rebookToken()).isNull();
    }

    private static RebookReservationRequest proven(RebookReservationRequest request, String token) {
        return new RebookReservationRequest(request.reservedAt(), request.usedPoint(), request.amount(),
                request.reserverName(), request.adultCount(), request.teenCount(), request.childCount(),
                request.requestNote(), token);
    }

    @Test
    void 만료_직전에_시작한_작성은_만료_직후에_증명으로_제출하고_증명_없는_제출은_거절한다() {
        long user = 1012L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 0);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);
        clock.advance(Duration.ofHours(24).minusNanos(1000));   // 만료 1µs 전 진입
        String token = service.startRebook(id).rebookToken();
        assertThat(token).isNotNull();

        clock.advance(Duration.ofNanos(2000));   // 만료 1µs 뒤 제출
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        long child = service.rebook(id, proven(full(SEVEN, 0, "예약자", null), token)).reservationId();
        assertThat(reservations.findById(child).orElseThrow().getOriginalReservationId()).isEqualTo(id);
    }

    @Test
    void 재요청_예약을_취소하면_유효기간_안에서만_같은_실패_예약에서_다시_요청할_수_있다() {
        long user = 1013L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 0);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);
        clock.advance(Duration.ofHours(1));
        String token = service.startRebook(id).rebookToken();
        long first = service.rebook(id, proven(full(SEVEN, 0, "예약자", null), token)).reservationId();
        // 진행 중인 재요청이 있으면 다른 내용은 충돌이다
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN.plusHours(1), 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);

        service.cancel(first);
        // 취소하면 대안 화면과 작성 시작은 진행 중인 재요청이 없는 상태로 돌아온다
        assertThat(service.getMyAlternatives(id).alternatives().rebookedReservationId()).isNull();
        var restarted = service.startRebook(id);
        assertThat(restarted.rebookedReservationId()).isNull();
        assertThat(restarted.rebookToken()).isEqualTo(token);
        long second = service.rebook(id, full(SEVEN.plusHours(1), 0, "예약자", null)).reservationId();
        assertThat(second).isNotEqualTo(first);
        assertThat(reservations.findActiveRebook(id).orElseThrow().getId()).isEqualTo(second);
        assertThat(service.getMyAlternatives(id).alternatives().rebookedReservationId()).isEqualTo(second);
        assertThat(service.rebook(id, full(SEVEN.plusHours(1), 0, "예약자", null)).reservationId()).isEqualTo(second);

        // 만료 뒤에 취소하면 작성 증명이 있어도 새로 요청할 수 없다(증명은 첫 제출에만 쓴다)
        service.cancel(second);
        clock.advance(Duration.ofHours(24));
        assertThatThrownBy(() -> service.rebook(id, proven(full(SEVEN.plusHours(2), 0, "예약자", null), token)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThat(reservations.findActiveRebook(id)).isEmpty();
    }

    @Test
    void 대안_식당_예약은_대안_화면과_같은_기준으로_실패_뒤_24시간_전까지만_실패_예약에_연결한다() {
        long user = 1011L;
        given(currentUser.currentUserId()).willReturn(user);
        given(restaurants.countActiveByIds(List.of(5L))).willReturn(1L);
        given(restaurants.existsById(5L)).willReturn(true);
        long id = anywhere(user, SIX, 0);
        service.setAlternativesByAdmin(id, List.of(5L));   // START에 실패 처리
        service.setAlternativesByAdmin(id, List.of(5L));   // 대안 재등록은 실패 시각을 옮기지 않는다

        clock.advance(Duration.ofHours(24).minusNanos(1000));
        long linked = service.create(new CreateReservationRequest(
                "예약자", 5L, SEVEN, 2, 0, 0, null, 0L, Reservation.BASE_FEE)).reservationId();
        assertThat(reservations.findById(linked).orElseThrow().getAlternativeSourceReservationId()).isEqualTo(id);

        clock.advance(Duration.ofNanos(1000));   // 정각 = 대안 화면 만료
        assertThat(service.getMyAlternatives(id).expired()).isTrue();
        long unlinked = service.create(new CreateReservationRequest(
                "예약자", 5L, SEVEN.plusDays(1), 2, 0, 0, null, 0L, Reservation.BASE_FEE)).reservationId();
        // 만료된 대안 식당을 일반 예약한 건은 일반 예약으로 본다 → 실패해도 일반 실패 알림 단계(FAILED)
        assertThat(reservations.findById(unlinked).orElseThrow().bookedFromAlternative()).isFalse();
    }

    @Test
    void 타인의_예약이나_실패하지_않은_예약은_재요청할_수_없다() {
        long owner = 1009L;
        long id = anywhere(owner, SIX, 0);
        given(currentUser.currentUserId()).willReturn(owner);
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);

        given(currentUser.currentUserId()).willReturn(1010L);
        assertThatThrownBy(() -> service.getMyAlternatives(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
        assertThat(entries.existsById(id)).isFalse();

        given(currentUser.currentUserId()).willReturn(owner);
        given(users.lockActiveUser(owner)).willReturn(false);   // 탈퇴한 회원
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.RESERVER_NOT_FOUND);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.RESERVER_NOT_FOUND);
        assertThat(entries.existsById(id)).isFalse();
    }

    @Test
    void 대안_식당은_최대_세_곳까지_어드민이_등록한_순서와_카드_정보를_보여준다() {
        long owner = 1004L;
        long id = reservations.saveAndFlush(Reservation.anywhere(owner, "예약자", "원래 식당", "도쿄",
                SIX, 1, 0, 0, null, 0, 4000)).getId();
        given(currentUser.currentUserId()).willReturn(owner);
        var ids = List.of(3L, 2L, 1L);
        given(restaurants.countActiveByIds(ids)).willReturn(3L);
        given(restaurants.findActiveDetails(any())).willAnswer(call ->
                call.<List<Long>>getArgument(0).stream().map(this::alternativeRestaurant).toList());
        service.setAlternativesByAdmin(id, ids);
        var cards = service.getMyAlternatives(id).alternatives().restaurants();
        assertThat(cards).extracting("restaurantId").containsExactly(3L, 2L, 1L);
        assertThat(cards.getFirst().rating()).isEqualByComparingTo("4.8");
        assertThat(cards.getFirst().foodCategory()).isEqualTo("교자");

        clock.advance(Duration.ofHours(1));
        var reordered = List.of(1L, 3L, 2L);
        given(restaurants.countActiveByIds(reordered)).willReturn(3L);
        service.setAlternativesByAdmin(id, reordered);
        assertThat(service.getAlternativesByAdmin(id).restaurants()).extracting("restaurantId")
                .containsExactly(1L, 3L, 2L);
        // 대안 재등록은 실패 시각(유효기간 기준)을 바꾸지 않는다
        assertThat(reservations.findById(id).orElseThrow().getFailedAt()).isEqualTo(START);
        assertThatThrownBy(() -> service.cancel(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.CANNOT_CANCEL);
        assertThatThrownBy(() -> service.changeStatusByAdmin(id, ReservationStatus.CONFIRMED))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_PAYMENT_TRANSITION);
    }

    @Test
    void 지난_일시의_새_요청은_거절하고_같은_내용의_재전송은_일시가_지나도_기존_예약을_돌려준다() {
        long user = 1009L;
        given(currentUser.currentUserId()).willReturn(user);
        long id = anywhere(user, SIX, 0);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);
        LocalDateTime past = LocalDateTime.ofInstant(START, ZoneId.of("Asia/Tokyo")).minusMinutes(1);
        assertThatThrownBy(() -> service.rebook(id, full(past, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_ALTERNATIVES);
        assertThat(reservations.existsByOriginalReservationId(id)).isFalse();

        long child = service.rebook(id, full(SEVEN, 0, "예약자", null)).reservationId();
        clock.set(SEVEN.plusDays(1).atZone(ZoneId.of("Asia/Tokyo")).toInstant());   // 방문 일시가 지난 뒤 재전송
        assertThat(service.rebook(id, full(SEVEN, 0, "예약자", null)).reservationId()).isEqualTo(child);
    }

    @Test
    void 잘못된_대안_식당은_거절하고_삭제된_식당으로는_재요청할_수_없다() {
        long owner = 1002L;
        long id = reservations.saveAndFlush(Reservation.standard(owner, "예약자", 17L, SIX,
                2, 0, 0, null, 0, 4000)).getId();
        given(currentUser.currentUserId()).willReturn(owner);
        assertThatThrownBy(() -> service.setAlternativesByAdmin(id, List.of(1L, 2L, 3L, 4L)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_ALTERNATIVES);
        assertThatThrownBy(() -> service.setAlternativesByAdmin(id, List.of(2L, 2L)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_ALTERNATIVES);
        assertThatThrownBy(() -> service.setAlternativesByAdmin(id, List.of(17L)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_ALTERNATIVES);
        assertThatThrownBy(() -> service.setAlternativesByAdmin(id, List.of(99L)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.INVALID_ALTERNATIVES);
        Reservation untouched = reservations.findById(id).orElseThrow();
        assertThat(untouched.getReservationStatus()).isEqualTo(ReservationStatus.REQUESTED);
        assertThat(untouched.getFailedAt()).isNull();

        service.setAlternativesByAdmin(id, List.of());
        assertThat(service.getMyAlternatives(id).sameRestaurantAvailable()).isFalse();
        assertThatThrownBy(() -> service.startRebook(id))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.RESTAURANT_NOT_FOUND);
        assertThatThrownBy(() -> service.rebook(id, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.RESTAURANT_NOT_FOUND);
        assertThat(reservations.existsByOriginalReservationId(id)).isFalse();
        given(restaurants.existsActiveById(17L)).willReturn(true);
        assertThat(service.getMyAlternatives(id).sameRestaurantAvailable()).isTrue();
        assertThat(service.startRebook(id).startedAt()).isNotNull();
        var created = service.rebook(id, full(SEVEN, 0, "예약자", null));
        assertThat(created.restaurantId()).isEqualTo(17L);
        assertThat(reservations.findById(created.reservationId()).orElseThrow().getReservationStatus())
                .isEqualTo(ReservationStatus.REQUESTED);
    }

    static class MutableClock extends Clock {

        private final AtomicReference<Instant> instant;
        private final ZoneId zone;

        MutableClock(AtomicReference<Instant> instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        void set(Instant value) {
            instant.set(value);
        }

        void advance(Duration duration) {
            instant.updateAndGet(value -> value.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant.get();
        }
    }
}
