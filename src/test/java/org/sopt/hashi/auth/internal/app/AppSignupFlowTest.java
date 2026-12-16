package org.sopt.hashi.auth.internal.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.account.PendingSignupCleanup;
import org.sopt.hashi.auth.internal.apple.AppleProviderClient;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.kakao.KakaoAppClient;
import org.sopt.hashi.auth.internal.kakao.KakaoOAuthClient;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.sopt.hashi.user.internal.phone.OctomoClient;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SharedMySql
@Testcontainers
@AutoConfigureMockMvc
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "apple.enabled=true", "apple.team-id=test",
        "apple.key-id=test", "apple.app-client-id=test", "apple.key-bucket=test", "apple.key-object=test",
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long", "hashi.signup-phone.enabled=true",
        "hashi.signup-phone.api-key=test", "hashi.signup-phone.hmac-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "kakao.client-id=test", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"})
class AppSignupFlowTest {
    private static final String SIGNUP = "/api/v1/users/onboarding";
    private static final String PHONE = "01012345678";
    private static final Map<String, String> PROFILE = Map.of("nickname", "테스트회원", "email", "test@example.com",
            "birthDate", "2000-01-01", "phone", PHONE);

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry properties) {
        properties.add("hashi.auth.review.enabled", () -> "true");
        properties.add("hashi.auth.review.login-id", () -> "test-review");
        String hash = new BCryptPasswordEncoder().encode("test-review-password");
        properties.add("hashi.auth.review.password-hash", () -> hash);
        properties.add("spring.data.redis.host", redis::getHost);
        properties.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtProvider jwt;
    @Autowired PendingSignupCleanup cleanup;
    @Autowired JdbcTemplate db;
    @MockitoBean AppleProviderClient apple;
    @MockitoBean KakaoAppClient kakao;
    @MockitoBean KakaoOAuthClient kakaoWeb;
    @MockitoBean OctomoClient sms;

    @Test
    void 애플_가입부터_앱_재로그인까지_같은_회원이고_카카오에서_같은_번호로_가입할_수_없다() throws Exception {
        when(apple.exchange(anyString())).thenReturn("AbC.123");
        when(sms.exists(anyString(), anyString())).thenReturn(true);
        var appleLogin = "/api/v1/auth/app/apple/login";
        String old = request(appleLogin, null, Map.of("authorizationCode", "first"), 200)
                .path("data").get("onboardingToken").asText();
        String token = request(appleLogin, null, Map.of("authorizationCode", "second"), 200)
                .path("data").get("onboardingToken").asText();
        request(SIGNUP, old, PROFILE, 401);
        assertThat(request(SIGNUP, token, PROFILE, 400).get("code").asText()).isEqualTo("USER-020");
        String id = request(SIGNUP + "/phone/challenges", token, Map.of("phone", PHONE), 200)
                .path("data").get("challengeId").asText();
        request(SIGNUP + "/phone/confirm", token, Map.of("phone", PHONE, "challengeId", id), 200);
        var result = request(SIGNUP, token, PROFILE, 201).path("data");
        long userId = result.get("userId").asLong();
        var tokens = result.get("tokens");
        var access = jwt.parse(tokens.get("accessToken").asText());
        assertThat(access.isApp()).isTrue();
        assertThat(access.subjectId()).isEqualTo(userId);
        request(SIGNUP, token, PROFILE, 401);
        assertThat(read("/reservations/me?status=UPCOMING", tokens.get("accessToken").asText())
                .path("totalCount").asInt(-1)).isZero();
        verifyWebViewSessionAndDeviceLogout(tokens, userId);
        var login = request(appleLogin, null, Map.of("authorizationCode", "third"), 200).path("data");
        assertThat(login.get("registered").asBoolean()).isTrue();
        assertThat(jwt.parse(login.path("tokens").get("accessToken").asText()).subjectId()).isEqualTo(userId);

        when(kakao.verify("kakao")).thenReturn(123L);
        String kakaoToken = request("/api/v1/auth/app/kakao/login", null, Map.of("kakaoAccessToken", "kakao"), 200)
                .path("data").get("onboardingToken").asText();
        var phone = request("/api/v1/users/availability", kakaoToken, Map.of("phone", PHONE), 200)
                .path("data").get("phone");
        assertThat(phone.get("available").asBoolean()).isFalse();
        assertThat(phone.get("message").asText()).isEqualTo("이미 가입된 휴대폰 번호예요. 기존에 가입한 방법으로 로그인해 주세요.");
        var duplicate = Map.of("nickname", "두번째회원", "email", "other@example.com", "birthDate", "2000-01-01", "phone", PHONE);
        assertThat(request(SIGNUP, kakaoToken, duplicate, 409).get("code").asText()).isEqualTo("USER-003");
    }

    @Test
    void 웹_카카오_가입은_웹_세션을_받고_애플에서_같은_번호로_가입할_수_없다() throws Exception {
        String phone = "01098765432";
        when(kakaoWeb.fetchKakaoId("web-code")).thenReturn(789L);
        when(sms.exists(anyString(), anyString())).thenReturn(true);
        var login = mvc.perform(post("/api/v1/auth/kakao/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("code", "web-code")))).andReturn().getResponse();
        assertThat(login.getStatus()).isEqualTo(200);
        String token = login.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .map(java.net.HttpCookie::parse).map(List::getFirst)
                .filter(cookie -> "signup_token".equals(cookie.getName()) && !cookie.getValue().isBlank())
                .findFirst().orElseThrow().getValue();
        String challenge = request(SIGNUP + "/phone/challenges", token, Map.of("phone", phone), 200)
                .path("data").get("challengeId").asText();
        request(SIGNUP + "/phone/confirm", token, Map.of("phone", phone, "challengeId", challenge), 200);
        var profile = Map.of("nickname", "웹회원", "email", "web@example.com", "phone", phone, "birthDate", "1993-02-01");
        var result = mvc.perform(post(SIGNUP).cookie(new Cookie("signup_token", token))
                .header(HttpHeaders.ORIGIN, "http://localhost:5173").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(profile))).andReturn().getResponse();
        assertThat(result.getStatus()).isEqualTo(201);
        assertThat(result.getHeaders(HttpHeaders.SET_COOKIE)).anyMatch(header -> header.startsWith("refresh_token="));
        assertThat(jwt.parse(result.getHeader(HttpHeaders.AUTHORIZATION).substring(7)).client()).isEqualTo("web");
        assertThat(mapper.readTree(result.getContentAsByteArray()).path("data").has("tokens")).isFalse();

        when(apple.exchange("apple-other")).thenReturn("other-sub");
        String appleToken = request("/api/v1/auth/app/apple/login", null, Map.of("authorizationCode", "apple-other"), 200)
                .path("data").get("onboardingToken").asText();
        var duplicate = Map.of("nickname", "다른회원", "email", "another@example.com", "phone", phone, "birthDate", "2000-01-01");
        assertThat(request(SIGNUP, appleToken, duplicate, 409).get("code").asText()).isEqualTo("USER-003");
    }

    @Test
    void 만료된_가입_대기만_정리하고_최근_가입_요청과_정식_계정은_보존한다() throws Exception {
        when(apple.exchange("pending")).thenReturn("pending-subject");
        when(apple.exchange("active")).thenReturn("active-subject");
        var path = "/api/v1/auth/app/apple/login";
        request(path, null, Map.of("authorizationCode", "pending"), 200);
        request(path, null, Map.of("authorizationCode", "active"), 200);
        db.update("INSERT INTO auth_account (provider, provider_user_id, user_id) VALUES ('APPLE','registered-subject',998)");
        db.update("UPDATE auth_account SET pending_expires_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE provider_user_id='pending-subject'");

        cleanup.purgeExpiredSignups();

        assertThat(db.queryForList("SELECT provider_user_id FROM auth_account WHERE provider_user_id IN ('pending-subject','active-subject','registered-subject')", String.class))
                .containsExactlyInAnyOrder("active-subject", "registered-subject");
    }

    @Test
    void 심사자는_앱과_웹에서_테스트_예약만_공유하고_실제_예약과_기기등록을_할_수_없다() throws Exception {
        insertRestaurant(901);
        String path = "/api/v1/auth/app/review/login";
        var credentials = Map.of("loginId", "test-review", "password", "test-review-password");
        request(path, null, Map.of("loginId", "test-review", "password", "wrong"), 401);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_account WHERE provider = 'STORE_REVIEW'", Integer.class)).isZero();
        db.update("""
                INSERT INTO users (nickname, name_eng, birth_date, phone, email)
                VALUES ('HASHI 심사 계정', 'Unrelated', '1990-01-01', '01055555555', 'unrelated@example.com')
                """);
        try {
            request(path, null, credentials, 503);
            assertThat(db.queryForObject("SELECT phone FROM users WHERE email = 'unrelated@example.com'", String.class))
                    .isEqualTo("01055555555");
        } finally {
            db.update("DELETE FROM users WHERE email = 'unrelated@example.com'");
        }
        var login = request(path, null, credentials, 200).path("data");
        assertThat(login.path("registered").asBoolean()).isTrue();
        assertThat(login.has("onboardingToken")).isFalse();
        String app = login.at("/tokens/accessToken").asText();
        long memberId = jwt.parse(app).subjectId();
        assertThat(memberId).isBetween(1L, 9_007_199_254_740_991L);
        String web = exchangeWebView(login.path("tokens"), memberId).access();
        for (String access : List.of(app, web)) {
            var me = read("/auth/me", access);
            assertThat(me.path("subjectId").asLong()).isEqualTo(memberId);
            assertThat(me.path("role").asText()).isEqualTo("USER");
            assertThat(me.path("storeReview").asBoolean()).isTrue();
            assertThat(read("/users/me", access).path("phoneVerified").asBoolean()).isTrue();
            var reservation = read("/reservations/me?status=UPCOMING", access).at("/reservations/0");
            assertThat(read("/reservations/" + reservation.get("reservationId"), access).get("amount").asLong()).isZero();
            var collection = read("/collections?restaurantId=901", access).at("/collections/0");
            assertThat(collection.path("saved").asBoolean()).isTrue();
            assertThat(read("/collections/" + collection.get("collectionId"), access).path("savedCount").asInt()).isOne();
            assertThat(read("/users/me/saved-restaurants/count", access).path("savedRestaurantCount").asInt()).isOne();
            assertThat(read("/users/me/restaurant-saves?restaurantIds=901", access)
                    .at("/restaurants/0/saved").asBoolean()).isTrue();
            assertThat(read("/collections/" + collection.get("collectionId") + "/restaurants", access)
                    .at("/content/0/restaurantId").asLong()).isEqualTo(901L);
            assertThat(read("/users/me/recent-restaurants", access).at("/content/0/restaurantId").asLong()).isEqualTo(901L);
            assertThat(read("/restaurants/save-counts?restaurantIds=901", access)
                    .at("/restaurants/0/saveCount").asLong(-1)).isZero();
            request("/api/v1/reservations", access, Map.of(), 400);
            request("/api/v1/reservations/anywhere", access, Map.of(), 400);
            request("/api/v1/reservations/1/rebook", access, Map.of(), 403);
            request("/api/v1/users/me/phone/challenges", access, Map.of(), 403);
            assertThat(mvc.perform(put("/api/v1/notification-devices/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)).andReturn().getResponse().getStatus()).isEqualTo(403);
            assertThat(mvc.perform(delete("/api/v1/users/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)).andReturn().getResponse().getStatus()).isEqualTo(403);
        }
        var again = request(path, null, credentials, 200);
        String other = again.at("/data/tokens/accessToken").asText();
        assertThat(jwt.parse(other).subjectId()).isEqualTo(memberId);
        verifyReviewReservations(app, web, other);
        read("/restaurants/901/summary", web);
        verifyReviewSaves(app, web, other);
        verifyRegularSaves(web);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ?", Integer.class, memberId)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM point_account WHERE user_id = ?", Integer.class, memberId)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM recent_restaurant WHERE user_id = ?", Integer.class,
                memberId)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM saved_restaurant s JOIN restaurant_collection c "
                + "ON c.id = s.collection_id WHERE c.user_id = ?", Integer.class, memberId)).isZero();
        db.update("UPDATE restaurant SET deleted = true WHERE id = 901");
        assertThat(read("/users/me/recent-restaurants", web).at("/content").size()).isZero();
        assertThat(read("/collections", web).at("/collections/0/savedCount").asInt(-1)).isZero();
        db.update("UPDATE restaurant SET deleted = false WHERE id = 901");
        assertThat(read("/collections", other).at("/collections/0/savedCount").asInt()).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM restaurant_collection WHERE user_id = ?", Integer.class, memberId)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM reservation WHERE user_id = ?", Integer.class, memberId)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_account WHERE user_id = ? AND provider <> 'STORE_REVIEW'", Integer.class, memberId)).isZero();
        String refresh = login.at("/tokens/refreshToken").asText();
        var rotated = request("/api/v1/auth/app/reissue", null, Map.of("refreshToken", refresh), 200);
        assertThat(read("/auth/me", rotated.at("/data/accessToken").asText()).path("storeReview").asBoolean()).isTrue();
        var restored = exchangeWebView(rotated.path("data"), memberId);
        assertThat(read("/reservations/me?status=CANCELED", restored.access()).path("totalCount").asInt()).isEqualTo(2);
        assertThat(read("/users/me/saved-restaurants/count", restored.access()).path("savedRestaurantCount").asInt(-1))
                .isZero();
        request("/api/v1/auth/app/logout", null, Map.of("refreshToken", rotated.at("/data/refreshToken").asText()), 200);
        for (var retired : List.of(app, restored.access())) {
            assertThat(mvc.perform(get("/api/v1/users/me/saved-restaurants/count")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + retired)).andReturn().getResponse().getStatus()).isEqualTo(401);
            assertThat(mvc.perform(get("/api/v1/reservations/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + retired))
                    .andReturn().getResponse().getStatus()).isEqualTo(401);
        }
    }

    private void insertRestaurant(long id) {
        db.update("""
                INSERT INTO restaurant (id, name, local_name, summary, description, address, area,
                    genre, food_category, place_type, price_currency, price_min, price_max,
                    rating_sum, review_count, rating, deleted, created_at, updated_at)
                VALUES (?, 'sample', 'fixture', 'summary', 'description', 'address', 'area',
                    'SUSHI', 'food', 'RESTAURANT', 'JPY', 100, 200, 0, 0, 0.0, FALSE, NOW(6), NOW(6))
                """, id);
    }

    private void verifyRegularSaves(String review) throws Exception {
        db.update("""
                INSERT INTO users (nickname, name_eng, birth_date, phone, email)
                VALUES ('일반 회원', 'Regular', '1990-01-01', '01055555556', 'regular@example.com')
                """);
        Long userId = db.queryForObject("SELECT id FROM users WHERE email = 'regular@example.com'", Long.class);
        String access = jwt.createSessionAccessToken(userId, UUID.randomUUID().toString(), "app");
        var response = request("/api/v1/collections", access,
                Map.of("name", "일반 컬렉션", "color", "blue", "visibility", "public"), 201);
        String collection = "/collections/" + response.at("/data/collectionId").asLong();
        String path = "/api/v1" + collection + "/restaurants";
        request(path, access, Map.of("restaurantId", 901), 201);
        assertThat(db.queryForObject("SELECT save_count FROM restaurant WHERE id = 901", Long.class)).isOne();

        assertThat(read(collection, review).path("savedCount").asInt()).isOne();
        removeSaves(path, review, "901", 404);
        request(path, review, Map.of("restaurantId", 901), 404);
        assertThat(read(collection + "/restaurants", access).path("totalCount").asInt()).isOne();

        removeSaves(path, access, "901", 200);
        assertThat(db.queryForObject("SELECT save_count FROM restaurant WHERE id = 901", Long.class)).isZero();
    }

    private void verifyReviewSaves(String app, String web, String other) throws Exception {
        long id = read("/collections", app).at("/collections/0/collectionId").asLong();
        String collection = "/collections/" + id;
        String path = "/api/v1" + collection + "/restaurants";
        var body = Map.of("restaurantId", 901);
        long initial = read(collection + "/map-markers", web).path("collectionVersion").asLong();
        request(path, app, body, 409);
        request("/api/v1/collections/" + (id + 1) + "/restaurants", web, body, 404);
        request(path + "/move", web, Map.of(), 403);
        removeSaves(path, web, "901,902", 404);
        assertThat(read(collection, app).path("savedCount").asInt()).isOne();

        removeSaves(path, web, "901", 200);
        assertThat(read(collection + "/restaurants", app).path("content").size()).isZero();
        assertThat(read("/collections?restaurantId=901", app).at("/collections/0/saved").asBoolean(true)).isFalse();
        assertThat(read("/users/me/recent-restaurants", app).at("/content/0/saved").asBoolean(true)).isFalse();
        assertThat(read("/users/me/restaurant-saves?restaurantIds=901", app)
                .at("/restaurants/0/saved").asBoolean(true)).isFalse();
        var map = read(collection + "/map-markers", app);
        assertThat(map.path("visibleRestaurantCount").asInt(-1)).isZero();
        assertThat(map.path("collectionVersion").asLong()).isGreaterThan(initial);
        assertThat(read(collection, other).path("savedCount").asInt()).isOne();

        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> save = () -> mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + app)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                    .andReturn().getResponse().getStatus();
            var attempts = pool.invokeAll(List.of(save, save));
            assertThat(List.of(attempts.getFirst().get(), attempts.getLast().get())).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(read(collection, web).path("savedCount").asInt()).isOne();
        assertThat(read("/users/me/recent-restaurants", web).at("/content/0/saved").asBoolean()).isTrue();
        assertThat(read(collection + "/map-markers", web).path("visibleRestaurantCount").asInt()).isOne();
        assertThat(read("/restaurants/save-counts?restaurantIds=901", web)
                .at("/restaurants/0/saveCount").asInt(-1)).isZero();
        assertThat(db.queryForObject("SELECT save_count FROM restaurant WHERE id = 901", Long.class)).isZero();
        removeSaves(path, app, "901", 200);

        insertRestaurant(902);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> fromApp = () -> request(path, app, body, 201).at("/data/savedCount").asInt();
            Callable<Integer> fromWeb = () -> request(path, web, Map.of("restaurantId", 902), 201)
                    .at("/data/savedCount").asInt();
            var responses = pool.invokeAll(List.of(fromApp, fromWeb));
            assertThat(List.of(responses.getFirst().get(), responses.getLast().get())).containsExactlyInAnyOrder(1, 2);
        }
        assertThat(read(collection, app).path("savedCount").asInt()).isEqualTo(2);
        removeSaves(path, web, "901,902", 200);
        db.update("DELETE FROM restaurant WHERE id = 902");
    }

    private void removeSaves(String path, String access, String ids, int expected) throws Exception {
        var response = mvc.perform(delete(path).param("restaurantIds", ids)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)).andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(expected);
    }

    private void verifyReviewReservations(String app, String web, String other) throws Exception {
        String path = "/api/v1/reservations";
        String visit = java.time.LocalDate.now().plusDays(7) + "T18:30:00";
        var standard = Map.of("reserverName", "Demo", "restaurantId", 901, "reservedAt", visit,
                "adultCount", 2, "teenCount", 0, "childCount", 1, "requestNote", "창가", "usedPoint", 100, "amount", 3900);
        var invalid = new java.util.HashMap<String, Object>(standard);
        invalid.put("amount", 4000);
        assertThat(request(path, web, invalid, 400).path("code").asText()).isEqualTo("RESERVATION-006");
        var created = request(path, web, standard, 201).path("data");
        assertThat(created.path("reservationStatus").asText()).isEqualTo("REQUESTED");
        long id = created.path("reservationId").asLong();
        var detail = read("/reservations/" + id, app);
        assertThat(detail.path("restaurantId").asLong()).isEqualTo(901);
        assertThat(detail.path("reserverName").asText()).isEqualTo("Demo");
        assertThat(detail.path("requestNote").asText()).isEqualTo("창가");
        assertThat(detail.path("amount").asInt()).isEqualTo(3900);
        assertThat(detail.hasNonNull("depositAccount")).isFalse();
        assertThat(detail.hasNonNull("paymentDeadline")).isFalse();

        var anywhere = Map.of("reserverName", "Test", "restaurantName", "테스트 식당", "restaurantAddress", "도쿄",
                "reservedAt", visit, "adultCount", 1, "teenCount", 0, "childCount", 0, "amount", 4000);
        long second = request(path + "/anywhere", app, anywhere, 201).at("/data/reservationId").asLong();
        assertThat(read("/reservations/" + second, web).path("restaurantAddress").asText()).isEqualTo("도쿄");
        assertThat(read("/reservations/me?status=IN_PROGRESS", web).path("totalCount").asInt()).isEqualTo(2);
        assertThat(read("/reservations/me?status=IN_PROGRESS", other).path("totalCount").asInt(-1)).isZero();
        assertThat(mvc.perform(get(path + "/" + id).header(HttpHeaders.AUTHORIZATION, "Bearer " + other))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        request(path + "/" + id + "/cancel", other, Map.of(), 404);
        request(path + "/" + id + "/cancel", app, Map.of(), 200);
        request(path + "/" + id + "/cancel", web, Map.of(), 409);
        request(path + "/" + second + "/cancel", web, Map.of(), 200);
        assertThat(read("/reservations/" + id, web).path("reservationStatus").asText()).isEqualTo("CANCELED");
        assertThat(read("/reservations/me?status=IN_PROGRESS", app).path("totalCount").asInt(-1)).isZero();
    }

    @Test
    void 심사_로그인_시도_제한은_요청_주소별로_적용한다() throws Exception {
        String path = "/api/v1/auth/app/review/login";
        for (int i = 1; i <= 11; i++) {
            var result = mvc.perform(post(path).with(req -> {
                req.setRemoteAddr("192.0.2.5");
                return req;
            }).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(
                    Map.of("loginId", "x", "password", "가".repeat(30))))).andReturn().getResponse();
            assertThat(result.getStatus()).isEqualTo(i <= 10 ? 401 : 429);
            assertThat(result.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        }
    }

    private JsonNode read(String path, String access) throws Exception {
        var response = mvc.perform(get("/api/v1" + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return mapper.readTree(response.getContentAsByteArray()).get("data");
    }

    private record WebSession(String access, String refresh) { }

    private WebSession exchangeWebView(JsonNode tokens, long userId) throws Exception {
        String appAccess = tokens.path("accessToken").asText();

        String verifier = "v".repeat(43);
        var code = request("/api/v1/auth/webview/code", appAccess,
                Map.of("codeChallenge", SessionTokenStore.digest(verifier)), 200).path("data").get("code").asText();
        var exchange = mvc.perform(post("/api/v1/auth/webview/exchange").header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(
                        Map.of("code", code, "codeVerifier", verifier)))).andReturn().getResponse();
        assertThat(exchange.getStatus()).isEqualTo(200);
        var webCookie = new Cookie("refresh_token", java.net.HttpCookie.parse(exchange.getHeader(HttpHeaders.SET_COOKIE))
                .getFirst().getValue());
        var reissue = mvc.perform(post("/api/v1/auth/reissue").header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .cookie(webCookie)).andReturn().getResponse();
        assertThat(reissue.getStatus()).isEqualTo(200);
        assertThat(jwt.parse(reissue.getHeader(HttpHeaders.AUTHORIZATION).substring(7)).subjectId()).isEqualTo(userId);
        var refreshedWeb = java.net.HttpCookie.parse(reissue.getHeader(HttpHeaders.SET_COOKIE)).getFirst().getValue();

        return new WebSession(reissue.getHeader(HttpHeaders.AUTHORIZATION).substring(7), refreshedWeb);
    }

    private void verifyWebViewSessionAndDeviceLogout(JsonNode tokens, long userId) throws Exception {
        String appAccess = tokens.path("accessToken").asText();
        String installationId = UUID.randomUUID().toString();
        registerAppDevice(appAccess, installationId);
        assertThat(deviceUserId(installationId)).isEqualTo(userId);
        var refreshedWeb = exchangeWebView(tokens, userId).refresh();
        var rotated = request("/api/v1/auth/app/reissue", null, Map.of("refreshToken", tokens.get("refreshToken").asText()), 200);
        String refresh = rotated.path("data").path("refreshToken").asText();
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = mvc.perform(post("/api/v1/auth/app/logout")
                    .header("X-Installation-Id", installationId).contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(Map.of("refreshToken", refresh)))).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(mapper.readTree(response.getContentAsByteArray()).path("code").asText()).isEqualTo("AUTH-205");
            assertThat(deviceUserId(installationId)).isNull();
        }
        registerAppDevice(appAccess, installationId);
        assertThat(deviceUserId(installationId)).isNull();

        var loggedOut = mvc.perform(post("/api/v1/auth/reissue").header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .cookie(new Cookie("refresh_token", refreshedWeb))).andReturn().getResponse();
        assertThat(loggedOut.getStatus()).isEqualTo(401);
    }

    private void registerAppDevice(String accessToken, String installationId) throws Exception {
        var response = mvc.perform(put("/api/v1/notification-devices/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header("X-Installation-Id", installationId).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("platform", "IOS")))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    private Long deviceUserId(String installationId) {
        return db.queryForObject("SELECT user_id FROM notification_device WHERE installation_id = ?", Long.class,
                installationId);
    }

    private JsonNode request(String path, String token, Map<String, ?> body, int status) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s", path).isEqualTo(status);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        return mapper.readTree(response.getContentAsByteArray());
    }
}
