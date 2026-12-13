package org.sopt.hashi.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.auth.internal.jwt.OnboardingPrincipal;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.CompleteOnboardingRequest;
import org.sopt.hashi.user.dto.MyInfoResponse;
import org.sopt.hashi.user.dto.UpdateMyInfoRequest;
import org.sopt.hashi.user.internal.phone.OctomoClient;
import org.sopt.testsupport.SharedMySql;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 새 번호 인증과 프로필 저장이 실제 트랜잭션·유일 제약·외래키에서 함께 반영되거나 함께 되돌려지는지 확인한다. */
@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "hashi.signup-phone.enabled=true", "hashi.signup-phone.member-enabled=true", "hashi.signup-phone.api-key=local-fixture",
        "hashi.signup-phone.hmac-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class MemberPhoneChangeMySqlTest {
    private static final int ROUNDS = 12;

    @Autowired OnboardingService onboarding;
    @Autowired SignupPhoneService signupPhone;
    @Autowired MemberPhoneService memberPhone;
    @Autowired UserProfileService profiles;
    @Autowired FriendInviteService invites;
    @Autowired UserRepository users;
    @Autowired PointPort points;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean OctomoClient octomo;

    @BeforeEach
    void allowSimulatedMessage() {
        when(octomo.exists(anyString(), anyString())).thenReturn(true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 인증만_하고_나가면_기존_번호가_남고_저장하면_번호와_인증_상태가_바뀌며_초대_보상_이력은_그대로다() {
        long inviter = existing(1);
        signIn(inviter);
        String code = invites.getMine().inviteCode();
        var signup = request(2, code);
        authenticate(new OnboardingPrincipal(2L), AuthRoles.ONBOARDING);
        var issued = signupPhone.issue(signup.phone());
        signupPhone.confirm(signup.phone(), issued.challengeId());
        long member = onboarding.completeOnboarding(signup).userId();
        var rewardsBefore = rewardRows();
        String next = phone(3);

        signIn(member);
        var challenge = memberPhone.issue(next);
        assertThat(profiles.getMyInfo().phone()).isEqualTo(signup.phone());
        when(octomo.exists(anyString(), anyString())).thenReturn(false, true);
        assertThat(memberPhone.confirm(challenge.challengeId(), next)).isFalse();
        assertThat(memberPhone.confirm(challenge.challengeId(), next)).isTrue();

        // 인증을 마쳐도 저장 전에는 기존 번호와 그 인증 상태가 유지되고, 다른 필드만 저장해도 인증은 남는다.
        MyInfoResponse renamed = profiles.updateMyInfo(new UpdateMyInfoRequest("새닉네임2", null, null, null, null, null));
        assertThat(renamed.phone()).isEqualTo(signup.phone());
        assertThat(renamed.phoneVerified()).isTrue();

        MyInfoResponse saved = save(next);
        assertThat(saved.phone()).isEqualTo(next);
        assertThat(saved.phoneVerified()).isTrue();
        assertThat(verifiedPhones()).contains(next).doesNotContain(signup.phone());
        // 응답을 받지 못해 같은 저장을 다시 보내도 이미 반영된 번호라 인증을 다시 요구하지 않는다.
        assertThat(save(next).phoneVerified()).isTrue();

        assertThat(rewardRows()).isEqualTo(rewardsBefore);
        assertThat(points.getBalance(member)).isEqualTo(4000);
        assertThat(points.getBalance(inviter)).isEqualTo(4000);
    }

    @Test
    void 이_회원이_지금_제출한_번호로_확인을_마친_유효한_인증이_아니면_저장을_거절하고_번호를_유지한다() {
        long member = existing(11);
        long other = existing(12);
        String mine = phone(13);
        String others = phone(14);

        signIn(member);
        rejectsWithoutProof(mine);
        var unconfirmed = memberPhone.issue(mine);
        rejectsWithoutProof(mine);

        signIn(other);
        var othersChallenge = memberPhone.issue(others);
        assertThat(memberPhone.confirm(othersChallenge.challengeId(), others)).isTrue();

        signIn(member);
        assertThat(memberPhone.confirm(unconfirmed.challengeId(), mine)).isTrue();
        // 다른 회원이 인증한 번호와 그 요청 ID는 내 저장과 확인에 쓸 수 없다.
        rejectsWithoutProof(others);
        assertThatThrownBy(() -> memberPhone.confirm(othersChallenge.challengeId(), others))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        // 내가 인증한 번호와 다른 번호를 제출해도 인증은 소비되지 않는다.
        rejectsWithoutProof(phone(15));

        // 확인을 마친 인증도 보관 기한이 지나면 쓸 수 없다.
        jdbc.update("UPDATE signup_phone_challenge SET expires_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE challenge_id=?",
                unconfirmed.challengeId().toString());
        rejectsWithoutProof(mine);

        // 다른 번호로 다시 발급하면 앞서 확인한 번호의 인증은 사라진다. 발급 한도(5분 3회)는 테스트 진행을 위해 비운다.
        jdbc.update("DELETE FROM signup_phone_rate_limit");
        var first = memberPhone.issue(mine);
        assertThat(memberPhone.confirm(first.challengeId(), mine)).isTrue();
        memberPhone.issue(phone(15));
        rejectsWithoutProof(mine);

        // 새 번호를 인증한 뒤 저장된 번호로 다시 발급하면 번호를 바꾸지 않기로 한 것이라 새 번호 인증은 사라진다.
        jdbc.update("DELETE FROM signup_phone_rate_limit");
        var again = memberPhone.issue(mine);
        assertThat(memberPhone.confirm(again.challengeId(), mine)).isTrue();
        memberPhone.issue(null);
        rejectsWithoutProof(mine);
        assertThat(profiles.getMyInfo().phone()).isEqualTo(phone(11));
    }

    @Test
    void 저장이_실패해_롤백되면_번호와_인증이_모두_남아_다시_인증하지_않고_재시도할_수_있다() {
        long member = existing(21);
        String next = phone(22);
        signIn(member);
        var challenge = memberPhone.issue(next);
        assertThat(memberPhone.confirm(challenge.challengeId(), next)).isTrue();

        // 번호 인증을 사용한 뒤 같은 요청의 사진 교체가 실패한다.
        assertThatThrownBy(() -> profiles.updateMyInfo(
                new UpdateMyInfoRequest("닉네임22", null, null, next, null, UUID.randomUUID())))
                .isInstanceOf(BusinessException.class);
        MyInfoResponse unchanged = profiles.getMyInfo();
        assertThat(unchanged.phone()).isEqualTo(phone(21));
        assertThat(unchanged.nickname()).isEqualTo("friend21");

        assertThat(save(next).phoneVerified()).isTrue();
        // 한 번 저장에 사용한 인증은 다시 쓸 수 없다.
        jdbc.update("UPDATE users SET phone=? WHERE id=?", phone(21), member);
        rejectsWithoutProof(next);
    }

    @Test
    void 인증_후_다른_가입이_먼저_번호를_쓰거나_가입이나_다른_회원의_변경과_동시에_저장해도_한_회원만_그_번호를_갖는다() throws Exception {
        long late = existing(31);
        String taken = phone(32);
        signIn(late);
        var challenge = memberPhone.issue(taken);
        assertThat(memberPhone.confirm(challenge.challengeId(), taken)).isTrue();
        existing(32);
        assertThatThrownBy(() -> save(taken))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.DUPLICATE_MEMBER_PHONE);
        assertThat(profiles.getMyInfo().phone()).isEqualTo(phone(31));

        // 어느 쪽이 먼저 유일 인덱스를 잡는지는 실행마다 달라 여러 번 겨룬다. 홀수 회차의 회원은 기존 번호를 인증해 둬서
        // 번호가 바뀔 때 외래키가 기존 인증 행을 끊는 경로도 함께 겨룬다.
        for (long round = 0; round < ROUNDS; round++) {
            long seed = 100 + round * 3;
            String contested = phone(seed + 2);
            long member = existing(seed);
            if (round % 2 == 1) {
                signIn(member);
                assertThat(memberPhone.confirm(memberPhone.issue(null).challengeId(), null)).isTrue();
            }
            long rivalSeed = seed + 1;
            if (round % 4 < 2) {
                race(member, contested, start -> {
                    authenticate(new OnboardingPrincipal(rivalSeed), AuthRoles.ONBOARDING);
                    var issued = signupPhone.issue(contested);
                    signupPhone.confirm(contested, issued.challengeId());
                    var signup = request(rivalSeed, null);
                    return attempt(start, () -> onboarding.completeOnboarding(new CompleteOnboardingRequest(signup.nickname(),
                            signup.nameEng(), signup.birthDate(), contested, signup.email(), null, null, null)));
                });
            } else {
                long rival = existing(rivalSeed);
                race(member, contested, start -> changeAfterProof(rival, contested, start));
            }
        }
    }

    private interface Rival {
        UserErrorCode run(CyclicBarrier start) throws Exception;
    }

    private void race(long member, String contested, Rival rival) throws Exception {
        signIn(member);
        String before = profiles.getMyInfo().phone();
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var rivalResult = pool.submit(() -> rival.run(start));
            var memberResult = pool.submit(() -> changeAfterProof(member, contested, start));
            UserErrorCode rivalError = rivalResult.get(30, TimeUnit.SECONDS);
            UserErrorCode memberError = memberResult.get(30, TimeUnit.SECONDS);
            // 진 쪽이 가입이면 가입 문구, 회원이면 수정 문구의 오류라 코드로 비교한다.
            assertThat(new String[] {code(rivalError), code(memberError)}).containsExactlyInAnyOrder(null, "USER-003");
            signIn(member);
            assertThat(profiles.getMyInfo().phone()).isEqualTo(memberError == null ? contested : before);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE phone=?", Integer.class, contested)).isOne();
    }

    private static String code(UserErrorCode error) {
        return error == null ? null : error.getCode();
    }

    private UserErrorCode changeAfterProof(long member, String number, CyclicBarrier start) throws Exception {
        signIn(member);
        var challenge = memberPhone.issue(number);
        assertThat(memberPhone.confirm(challenge.challengeId(), number)).isTrue();
        return attempt(start, () -> save(number));
    }

    private UserErrorCode attempt(CyclicBarrier start, Runnable action) throws Exception {
        try {
            start.await(15, TimeUnit.SECONDS);
            action.run();
            return null;
        } catch (BusinessException e) {
            return (UserErrorCode) e.getErrorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void rejectsWithoutProof(String number) {
        String before = profiles.getMyInfo().phone();
        assertThatThrownBy(() -> save(number))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        assertThat(profiles.getMyInfo().phone()).isEqualTo(before);
    }

    private MyInfoResponse save(String number) {
        return profiles.updateMyInfo(new UpdateMyInfoRequest(null, null, null, number, null, null));
    }

    private List<String> verifiedPhones() {
        return jdbc.queryForList("SELECT phone FROM member_phone_verification WHERE verified AND phone IS NOT NULL", String.class);
    }

    private List<java.util.Map<String, Object>> rewardRows() {
        return jdbc.queryForList("SELECT HEX(phone_digest) AS digest, user_id, withdrawn_at FROM invite_rewarded_phone ORDER BY 1");
    }

    private long existing(long id) {
        var request = request(id, null);
        return users.saveAndFlush(User.onboard(request.nickname(), null, request.birthDate(), request.phone(),
                request.email(), null)).getId();
    }

    private CompleteOnboardingRequest request(long id, String code) {
        return new CompleteOnboardingRequest("friend" + id, "FRIEND", LocalDate.of(2000, 1, 1),
                phone(id), "friend" + id + "@example.test", null, null, code);
    }

    private static String phone(long id) {
        return "010%08d".formatted(id);
    }

    private void signIn(long userId) {
        authenticate(new MemberPrincipal(userId), AuthRoles.USER);
    }

    private void authenticate(Object principal, String role) {
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(role)));
        authentication.setDetails(UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
