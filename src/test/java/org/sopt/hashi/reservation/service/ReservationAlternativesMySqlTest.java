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
        assertThat(reservations.findActiveRebook(id)).isEmpty();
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
        assertThat(reservations.findActiveRebook(id)).isEmpty();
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
        assertThat(reservations.findActiveRebook(id)).isEmpty();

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

    // 6시 예약 실패 → 7시 재요청 → 고객 취소 → 8시 재요청 (작업 03 확정 정책)
    private static final LocalDateTime EIGHT = SEVEN.plusHours(1);

    private long failedAtSix(long user, long usedPoint) {
        long id = anywhere(user, SIX, usedPoint);
        service.changeStatusByAdmin(id, ReservationStatus.FAILED);
        return id;
    }

    private long countRebooks(long originalId) {
        return reservations.findAll().stream().filter(r -> Long.valueOf(originalId).equals(r.getOriginalReservationId()))
                .count();
    }

    @Test
    void 일곱시_요청이_진행_중이면_실패_알림_재진입은_일곱시_예약으로_연결하고_추가_예약을_만들지_않는다() {
        long user = 1101L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        String token = service.startRebook(six).rebookToken();
        long seven = service.rebook(six, proven(full(SEVEN, 0, "예약자", null), token)).reservationId();

        clock.advance(Duration.ofHours(2));
        assertThat(service.getMyAlternatives(six).alternatives().rebookedReservationId()).isEqualTo(seven);
        var reentered = service.startRebook(six);
        assertThat(reentered.rebookedReservationId()).isEqualTo(seven);
        assertThat(reentered.rebookToken()).isNull();
        // 같은 내용의 재전송(증명 유무와 관계없이)은 7시 예약, 다른 시간은 충돌
        assertThat(service.rebook(six, proven(full(SEVEN, 0, "예약자", null), token)).reservationId()).isEqualTo(seven);
        assertThat(service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId()).isEqualTo(seven);
        assertThatThrownBy(() -> service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(countRebooks(six)).isEqualTo(1);
    }

    @Test
    void 일곱시_요청을_고객이_취소하면_최초_24시간_안에_같은_실패_알림에서_여덟시로_다시_요청하고_취소_이력은_남는다() {
        long user = 1102L;
        given(currentUser.currentUserId()).willReturn(user);
        points.earn(user, 3000, "가입", PointSourceType.USER, user);
        long six = failedAtSix(user, 0);
        String firstToken = service.startRebook(six).rebookToken();
        long seven = service.rebook(six, proven(full(SEVEN, 1000, "예약자", null), firstToken)).reservationId();
        assertThat(points.getBalance(user)).isEqualTo(2000);

        clock.advance(Duration.ofHours(20));
        service.cancel(seven);
        assertThat(points.getBalance(user)).isEqualTo(3000);   // 확정 전 취소는 사용 포인트를 돌려준다
        var shown = service.getMyAlternatives(six);
        assertThat(shown.alternatives().rebookedReservationId()).isNull();
        assertThat(shown.expired()).isFalse();
        assertThat(shown.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));   // 취소·재진입으로 늘지 않는다
        assertThat(shown.rejectedTimes()).containsExactly(SIX);   // 고객이 취소한 7시는 거절 시간이 아니다

        var restarted = service.startRebook(six);
        assertThat(restarted.rebookedReservationId()).isNull();
        assertThat(restarted.rebookToken()).isNotNull().isNotEqualTo(firstToken);
        assertThat(restarted.startedAt()).isEqualTo(clock.instant());
        assertThat(restarted.expiresAt()).isEqualTo(START.plus(Duration.ofHours(24)));
        assertThat(service.startRebook(six).rebookToken()).isEqualTo(restarted.rebookToken());

        long eight = service.rebook(six, proven(full(EIGHT, 1000, "예약자", null), restarted.rebookToken())).reservationId();
        assertThat(eight).isNotEqualTo(seven);
        assertThat(points.getBalance(user)).isEqualTo(2000);
        Reservation canceledSeven = reservations.findById(seven).orElseThrow();
        assertThat(canceledSeven.getReservationStatus()).isEqualTo(ReservationStatus.CANCELED);
        assertThat(canceledSeven.getReservedAt()).isEqualTo(SEVEN);
        assertThat(canceledSeven.getOriginalReservationId()).isEqualTo(six);
        assertThat(canceledSeven.getRebookReleasedAt()).isNotNull();
        assertThat(reservations.findActiveRebook(six).orElseThrow().getId()).isEqualTo(eight);
        assertThat(service.getMyAlternatives(six).alternatives().rebookedReservationId()).isEqualTo(eight);
        assertThat(countRebooks(six)).isEqualTo(2);
        // 고객이 취소한 7시는 같은 흐름에서도 다시 고를 수 있다(8시 취소 뒤 새 작성으로 7시 재요청)
        service.cancel(eight);
        String third = service.startRebook(six).rebookToken();
        long sevenAgain = service.rebook(six, proven(full(SEVEN, 0, "예약자", null), third)).reservationId();
        assertThat(sevenAgain).isNotIn(seven, eight);
    }

    @Test
    void 취소_전_요청이_늦게_재전송되면_새_예약과_추가_포인트_차감이_없다() {
        long user = 1103L;
        given(currentUser.currentUserId()).willReturn(user);
        points.earn(user, 1000, "가입", PointSourceType.USER, user);
        long six = failedAtSix(user, 0);
        String token = service.startRebook(six).rebookToken();
        RebookReservationRequest sevenRequest = proven(full(SEVEN, 1000, "예약자", null), token);
        long seven = service.rebook(six, sevenRequest).reservationId();
        service.cancel(seven);
        assertThat(points.getBalance(user)).isEqualTo(1000);

        // 취소 전 요청의 늦은 재전송: 쓴 증명이든 증명 없는 이전 버전 본문이든 취소된 7시 예약을 그대로 돌려준다
        assertThat(service.rebook(six, sevenRequest).reservationId()).isEqualTo(seven);
        assertThat(service.rebook(six, full(SEVEN, 1000, "예약자", null)).reservationId()).isEqualTo(seven);
        // 새 작성을 시작한 뒤에도 이전 증명은 새 예약을 만들지 않는다
        String fresh = service.startRebook(six).rebookToken();
        assertThat(service.rebook(six, sevenRequest).reservationId()).isEqualTo(seven);
        // 새 작성의 증명 없이 다른 내용을 보내면 다시 시작하라고 알린다
        assertThatThrownBy(() -> service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOK_RESTART_REQUIRED);
        assertThatThrownBy(() -> service.rebook(six, full(EIGHT, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOK_RESTART_REQUIRED);
        assertThat(reservations.findActiveRebook(six)).isEmpty();
        assertThat(countRebooks(six)).isEqualTo(1);
        assertThat(points.getBalance(user)).isEqualTo(1000);
        assertThat(fresh).isNotEqualTo(token);

        // 8시를 새로 만든 뒤에도 7시 요청의 늦은 재전송은 취소된 7시를 돌려준다. 8시와 다른 새 내용은 기존대로 충돌이다
        long eight = service.rebook(six, proven(full(EIGHT, 0, "예약자", null), fresh)).reservationId();
        assertThat(service.rebook(six, sevenRequest).reservationId()).isEqualTo(seven);
        assertThat(service.rebook(six, full(SEVEN, 1000, "예약자", null)).reservationId()).isEqualTo(seven);
        assertThat(service.rebook(six, proven(full(EIGHT, 0, "예약자", null), fresh)).reservationId()).isEqualTo(eight);
        assertThatThrownBy(() -> service.rebook(six, full(EIGHT.plusHours(1), 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(countRebooks(six)).isEqualTo(2);
        assertThat(points.getBalance(user)).isEqualTo(1000);
    }

    @Test
    void 취소_뒤_새_요청을_동시에_두_번_제출해도_새_예약은_한_건이고_포인트는_한_번만_차감한다() throws Exception {
        long user = 1104L;
        given(currentUser.currentUserId()).willReturn(user);
        points.earn(user, 2000, "가입", PointSourceType.USER, user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 1000, "예약자", null)).reservationId();
        service.cancel(seven);
        String token = service.startRebook(six).rebookToken();

        var start = new CyclicBarrier(2);
        Callable<Long> request = () -> {
            start.await(10, TimeUnit.SECONDS);
            return service.rebook(six, proven(full(EIGHT, 1000, "예약자", null), token)).reservationId();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(request);
            var b = pool.submit(request);
            assertThat(a.get(15, TimeUnit.SECONDS)).isEqualTo(b.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertThat(countRebooks(six)).isEqualTo(2);   // 취소된 7시 + 8시 한 건
        assertThat(points.getBalance(user)).isEqualTo(1000);
        // 서로 다른 내용을 동시에 보내도 진행 중인 재요청은 하나다
        long eight = reservations.findActiveRebook(six).orElseThrow().getId();
        service.cancel(eight);
        String next = service.startRebook(six).rebookToken();
        var race = new CyclicBarrier(2);
        var pool2 = Executors.newFixedThreadPool(2);
        try {
            var a = pool2.submit(() -> {
                race.await(10, TimeUnit.SECONDS);
                return service.rebook(six, proven(full(EIGHT.plusHours(1), 500, "예약자", null), next)).reservationId();
            });
            var b = pool2.submit(() -> {
                race.await(10, TimeUnit.SECONDS);
                return service.rebook(six, proven(full(EIGHT.plusHours(2), 500, "예약자", null), next)).reservationId();
            });
            int succeeded = 0;
            for (var future : List.of(a, b)) {
                try {
                    future.get(15, TimeUnit.SECONDS);
                    succeeded++;
                } catch (java.util.concurrent.ExecutionException e) {
                    assertThat(e.getCause()).hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
                }
            }
            assertThat(succeeded).isEqualTo(1);
        } finally {
            pool2.shutdownNow();
        }
        assertThat(points.getBalance(user)).isEqualTo(1500);
        assertThat(reservations.findActiveRebook(six)).isPresent();
    }

    @Test
    void 취소_뒤_새_작성_시작은_최초_마감_직전까지만_되고_마감_전에_시작한_화면은_마감_뒤에도_제출한다() {
        long user = 1105L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.cancel(seven);

        clock.set(START.plus(Duration.ofHours(24)).minusNanos(1000));   // 마감 1µs 전: 새 작성 시작 가능
        String token = service.startRebook(six).rebookToken();
        assertThat(token).isNotNull();
        clock.set(START.plus(Duration.ofHours(24)));   // 마감 정각: 새 작성 시작 불가(재진입도 같다)
        assertThatThrownBy(() -> service.startRebook(six))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThat(service.getMyAlternatives(six).expired()).isTrue();
        clock.set(START.plus(Duration.ofHours(24)).plusNanos(1000));   // 마감 1µs 뒤
        assertThatThrownBy(() -> service.startRebook(six))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        // 마감 뒤 증명 없는 제출은 만료, 마감 전에 시작한 화면의 증명으로는 제출된다
        assertThatThrownBy(() -> service.rebook(six, full(EIGHT, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        long eight = service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)).reservationId();
        assertThat(service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)).reservationId()).isEqualTo(eight);
        // 마감 뒤 8시도 취소하면, 쓴 증명으로는 새 예약을 만들 수 없다
        service.cancel(eight);
        assertThatThrownBy(() -> service.rebook(six, proven(full(EIGHT.plusHours(1), 0, "예약자", null), token)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.ALTERNATIVES_EXPIRED);
        assertThat(service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)).reservationId()).isEqualTo(eight);
        assertThat(countRebooks(six)).isEqualTo(2);
    }

    @Test
    void 식당이_일곱시도_거절하면_새_실패_예약에서_이어가고_과거_거절_시간은_계속_막는다() {
        long user = 1106L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.changeStatusByAdmin(seven, ReservationStatus.FAILED);

        // 실패한 7시가 자리를 차지하므로 6시 실패 알림에서는 다시 요청하지 않는다
        assertThat(service.startRebook(six).rebookedReservationId()).isEqualTo(seven);
        assertThatThrownBy(() -> service.rebook(six, full(EIGHT, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(service.getMyAlternatives(seven).rejectedTimes()).containsExactly(SIX, SEVEN);
        for (LocalDateTime rejected : List.of(SIX, SEVEN)) {
            assertThatThrownBy(() -> service.rebook(seven, full(rejected, 0, "예약자", null)))
                    .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REJECTED_TIME);
        }
        long eight = service.rebook(seven, full(EIGHT, 0, "예약자", null)).reservationId();
        assertThat(reservations.findById(eight).orElseThrow().getOriginalReservationId()).isEqualTo(seven);
    }

    @Test
    void 일곱시를_취소하고_요청한_여덟시를_식당이_거절하면_여덟시_실패에서_이어가고_취소한_일곱시는_고를_수_있다() {
        long user = 1109L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.cancel(seven);
        String token = service.startRebook(six).rebookToken();
        long eight = service.rebook(six, proven(full(EIGHT, 0, "예약자", null), token)).reservationId();
        service.changeStatusByAdmin(eight, ReservationStatus.FAILED);

        assertThat(service.startRebook(six).rebookedReservationId()).isEqualTo(eight);
        assertThat(service.getMyAlternatives(eight).rejectedTimes()).containsExactly(SIX, EIGHT);
        for (LocalDateTime rejected : List.of(SIX, EIGHT)) {
            assertThatThrownBy(() -> service.rebook(eight, full(rejected, 0, "예약자", null)))
                    .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REJECTED_TIME);
        }
        long sevenAgain = service.rebook(eight, full(SEVEN, 0, "예약자", null)).reservationId();
        assertThat(sevenAgain).isNotEqualTo(seven);
        assertThat(reservations.findById(sevenAgain).orElseThrow().getOriginalReservationId()).isEqualTo(eight);
    }

    @Test
    void 취소한_일곱시를_다시_요청했다가_식당이_거절하면_그_요청의_재전송은_취소된_예약이_아니라_충돌이다() {
        long user = 1111L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.cancel(seven);
        String token = service.startRebook(six).rebookToken();
        long sevenAgain = service.rebook(six, proven(full(SEVEN, 0, "예약자", null), token)).reservationId();
        service.changeStatusByAdmin(sevenAgain, ReservationStatus.FAILED);

        // 실패한 재요청과 같은 내용은 그 실패 예약에서 다시 요청해야 하므로, 같은 내용의 취소 기록이 있어도 충돌이다
        assertThatThrownBy(() -> service.rebook(six, full(SEVEN, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(service.startRebook(six).rebookedReservationId()).isEqualTo(sevenAgain);
        assertThat(countRebooks(six)).isEqualTo(2);
    }

    @Test
    void 입금_대기_중인_재요청을_고객이_취소해도_재요청_자리를_비운다() {
        long user = 1110L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.changeStatusByAdmin(seven, ReservationStatus.AWAITING_PAYMENT);
        service.cancel(seven);

        assertThat(reservations.findById(seven).orElseThrow().getRebookReleasedAt()).isNotNull();
        var restarted = service.startRebook(six);
        assertThat(restarted.rebookedReservationId()).isNull();
        long eight = service.rebook(six, proven(full(EIGHT, 0, "예약자", null), restarted.rebookToken())).reservationId();
        assertThat(reservations.findActiveRebook(six).orElseThrow().getId()).isEqualTo(eight);
    }

    @Test
    void 관리자_취소나_확정_뒤_취소된_재요청은_재요청_자리를_비우지_않는다() {
        long user = 1107L;
        given(currentUser.currentUserId()).willReturn(user);
        long six = failedAtSix(user, 0);
        long seven = service.rebook(six, full(SEVEN, 0, "예약자", null)).reservationId();
        service.changeStatusByAdmin(seven, ReservationStatus.CANCELED);   // 관리자 취소
        assertThat(service.startRebook(six).rebookedReservationId()).isEqualTo(seven);
        assertThatThrownBy(() -> service.rebook(six, full(EIGHT, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(reservations.findById(seven).orElseThrow().getRebookReleasedAt()).isNull();

        long otherUser = 1108L;
        given(currentUser.currentUserId()).willReturn(otherUser);
        long otherSix = failedAtSix(otherUser, 0);
        long confirmed = service.rebook(otherSix, full(SEVEN, 0, "예약자", null)).reservationId();
        service.changeStatusByAdmin(confirmed, ReservationStatus.AWAITING_PAYMENT);
        service.changeStatusByAdmin(confirmed, ReservationStatus.CONFIRMED);
        service.cancel(confirmed);   // 확정·입금 뒤 고객 취소
        assertThat(service.startRebook(otherSix).rebookedReservationId()).isEqualTo(confirmed);
        assertThatThrownBy(() -> service.rebook(otherSix, full(EIGHT, 0, "예약자", null)))
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REBOOKING_CONFLICT);
        assertThat(reservations.findById(confirmed).orElseThrow().getRebookReleasedAt()).isNull();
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
        assertThat(reservations.findActiveRebook(id)).isEmpty();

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
        assertThat(reservations.findActiveRebook(id)).isEmpty();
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
