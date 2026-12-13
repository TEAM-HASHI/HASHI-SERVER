package org.sopt.hashi.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.sopt.hashi.user.internal.phone.OctomoClient;
import org.sopt.testsupport.SharedMySql;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.auth.internal.jwt.OnboardingPrincipal;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.point.PointSourceType;
import org.sopt.hashi.point.domain.PointTransactionRepository;
import org.sopt.hashi.point.domain.PointTransactionType;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.CompleteOnboardingRequest;
import org.sopt.hashi.user.dto.MyInfoResponse;
import org.sopt.hashi.user.dto.UpdateMyInfoRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "hashi.signup-phone.enabled=true", "hashi.signup-phone.member-enabled=true", "hashi.signup-phone.api-key=local-fixture",
        "hashi.signup-phone.hmac-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.storage.cloudfront-domain=https://cdn.hashi.test"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SharedMySql
class FriendInviteMySqlTest {
    @Autowired OnboardingService onboarding;
    @Autowired SignupPhoneService phone;
    @Autowired MemberPhoneService memberPhone;
    @Autowired org.sopt.hashi.user.domain.SignupPhoneStore phoneStore;
    @Autowired SignupPhonePolicy policy;
    @Autowired UserProfileService profiles;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockitoBean OctomoClient octomo;

    @BeforeEach
    void allowSimulatedMessage() {
        when(octomo.exists(anyString(), anyString())).thenReturn(true);
    }
    @Autowired FriendInviteService invites;
    @Autowired UserRepository users;
    @Autowired PointPort points;
    @Autowired PointTransactionRepository ledger;
    @Autowired TransactionTemplate transactions;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 동시_가입에서도_각_친구와_초대자에게_한번씩_지급하고_미회수액을_상계한다() throws Exception {
        long inviter = existing(1);
        authenticate(new MemberPrincipal(inviter), AuthRoles.USER);
        var invitation = invites.getMine();
        assertThat(invites.getMine()).isEqualTo(invitation);
        assertThat(invitation.inviteLink()).endsWith("?inviteCode=" + invitation.inviteCode());
        assertThat(invites.isValid(invitation.inviteCode())).isTrue();
        points.earnReviewReward(inviter, 901L);
        points.use(inviter, 500L, "예약", PointSourceType.RESERVATION, 902L);
        points.reclaimReviewReward(inviter, 901L);
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(signup(11, invitation.inviteCode(), start));
            var second = pool.submit(signup(12, invitation.inviteCode(), start));
            for (long friend : List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS))) {
                assertThat(users.findById(friend).orElseThrow().getInvitedByUserId()).isEqualTo(inviter);
                assertThat(points.getBalance(friend)).isEqualTo(4000);
                assertThat(ledger.findByTypeAndSourceTypeAndSourceId(PointTransactionType.EARN,
                        PointSourceType.INVITE_SENT, friend)).isPresent();
                assertThat(ledger.findByTypeAndSourceTypeAndSourceId(PointTransactionType.EARN,
                        PointSourceType.INVITE_RECEIVED, friend)).isPresent();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(points.getBalance(inviter)).isEqualTo(7500);
        authenticate(new OnboardingPrincipal(11L), AuthRoles.ONBOARDING);
        assertThatThrownBy(() -> onboarding.completeOnboarding(request(11, invitation.inviteCode())))
                .isInstanceOf(BusinessException.class);
        assertThat(points.getBalance(inviter)).isEqualTo(7500);
    }

    @Test
    void 입력값은_가입시에_다시_검증하고_코드없는_가입과_실패한_가입에는_보상을_주지_않는다() {
        long inviter = existing(2);
        authenticate(new MemberPrincipal(inviter), AuthRoles.USER);
        String code = invites.getMine().inviteCode();
        assertThat(invites.isValid(code)).isTrue();
        transactions.executeWithoutResult(tx -> users.findByIdForUpdate(inviter).orElseThrow().withdraw());
        assertThat(invites.isValid(code)).isFalse();
        authenticate(new OnboardingPrincipal(21L), AuthRoles.ONBOARDING);
        assertThatThrownBy(() -> onboarding.completeOnboarding(request(21, code)))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.INVALID_INVITE_CODE);
        assertThat(users.existsByNickname("friend21")).isFalse();
        prove(request(21, null).phone());
        long fresh = onboarding.completeOnboarding(request(21, null)).userId();
        assertThat(points.getBalance(fresh)).isZero();
        assertThat(users.findById(fresh).orElseThrow().getInvitedByUserId()).isNull();
        authenticate(new MemberPrincipal(fresh), AuthRoles.USER);
        String own = invites.getMine().inviteCode();
        authenticate(new OnboardingPrincipal(21L), AuthRoles.ONBOARDING);
        prove(request(22, own).phone());
        // 동일 소셜 주체가 다른 프로필로 자기 코드를 다시 제출해도 계정 연결과 보상이 함께 롤백된다.
        assertThatThrownBy(() -> onboarding.completeOnboarding(request(22, own)))
                .isInstanceOf(BusinessException.class);
        assertThat(users.existsByNickname("friend22")).isFalse();
        assertThat(points.getBalance(fresh)).isZero();
    }

    @Test
    void 가입이_롤백되면_양쪽_보상도_사라지고_재시도에서_한번만_지급된다() {
        long inviter = existing(3);
        authenticate(new MemberPrincipal(inviter), AuthRoles.USER);
        String code = invites.getMine().inviteCode().toLowerCase(java.util.Locale.ROOT);
        authenticate(new OnboardingPrincipal(31L), AuthRoles.ONBOARDING);
        prove(request(31, code).phone());
        transactions.executeWithoutResult(tx -> {
            onboarding.completeOnboarding(request(31, code));
            tx.setRollbackOnly();
        });
        assertThat(users.existsByNickname("friend31")).isFalse();
        assertThat(points.getBalance(inviter)).isZero();
        long friend = onboarding.completeOnboarding(request(31, code)).userId();
        assertThat(points.getBalance(friend)).isEqualTo(4000);
        assertThat(points.getBalance(inviter)).isEqualTo(4000);
    }

    private Callable<Long> signup(long id, String code, CyclicBarrier start) {
        return () -> {
            authenticate(new OnboardingPrincipal(id), AuthRoles.ONBOARDING);
            try {
                prove(request(id, code).phone());
                start.await(15, TimeUnit.SECONDS);
                return onboarding.completeOnboarding(request(id, code)).userId();
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private void prove(String number) {
        var issued = phone.issue(number);
        assertThat(phone.confirm(number, issued.challengeId())).isTrue();
    }

    @Test
    void 보상을_받은_번호로_탈퇴_후_재가입하면_인증은_필수이고_양쪽_보상은_건너뛴다() {
        long inviter = existing(40);
        authenticate(new MemberPrincipal(inviter), AuthRoles.USER);
        String code = invites.getMine().inviteCode();
        var first = request(41, code);
        authenticate(new OnboardingPrincipal(41L), AuthRoles.ONBOARDING);
        prove(first.phone());
        long firstId = onboarding.completeOnboarding(first).userId();
        authenticate(new MemberPrincipal(firstId), AuthRoles.USER);
        changePhone(request(43, null).phone());
        transactions.executeWithoutResult(tx -> users.findByIdForUpdate(firstId).orElseThrow().withdraw());

        authenticate(new OnboardingPrincipal(42L), AuthRoles.ONBOARDING);
        var next = request(42, code);
        var samePhone = new CompleteOnboardingRequest(next.nickname(), next.nameEng(), next.birthDate(), first.phone(),
                next.email(), null, null, code);
        assertThatThrownBy(() -> onboarding.completeOnboarding(samePhone))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        prove(first.phone());
        long nextId = onboarding.completeOnboarding(samePhone).userId();
        assertThat(points.getBalance(nextId)).isZero();
        assertThat(points.getBalance(inviter)).isEqualTo(4000);
    }

    @Test
    void 탈퇴_후_90일_이내_재가입은_보상이_없고_90일이_지나면_다시_지급한다() {
        long inviter = existing(90);
        authenticate(new MemberPrincipal(inviter), AuthRoles.USER);
        String code = invites.getMine().inviteCode();
        String number = request(91, code).phone();
        byte[] digest = policy.digest("reward-phone-v1", number);

        long first = signupWith(91, number, code);
        assertThat(points.getBalance(first)).isEqualTo(4000);
        assertThat(points.getBalance(inviter)).isEqualTo(4000);

        withdrawAt(first, digest, 89);
        long second = signupWith(92, number, code);
        assertThat(points.getBalance(second)).isZero();
        assertThat(points.getBalance(inviter)).isEqualTo(4000);

        withdrawAt(second, digest, 91);
        long third = signupWith(93, number, code);
        assertThat(points.getBalance(third)).isEqualTo(4000);
        assertThat(points.getBalance(inviter)).isEqualTo(8000);

        withdrawAt(third, digest, 91);
        phoneStore.purgeExpired();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_rewarded_phone WHERE phone_digest=?",
                Integer.class, digest)).isZero();
    }

    private long signupWith(long id, String number, String code) {
        var base = request(id, code);
        authenticate(new OnboardingPrincipal(id), AuthRoles.ONBOARDING);
        prove(number);
        return onboarding.completeOnboarding(new CompleteOnboardingRequest(base.nickname(), base.nameEng(),
                base.birthDate(), number, base.email(), null, null, code)).userId();
    }

    /** 탈퇴 처리 뒤 기록된 탈퇴 시각만 지정한 일수만큼 과거로 옮긴다. */
    private void withdrawAt(long userId, byte[] digest, int daysAgo) {
        transactions.executeWithoutResult(tx -> {
            users.findByIdForUpdate(userId).orElseThrow().withdraw();
            phoneStore.releaseOnWithdrawal(userId);
        });
        jdbc.update("UPDATE invite_rewarded_phone SET withdrawn_at=UTC_TIMESTAMP(6) - INTERVAL ? DAY WHERE phone_digest=?",
                daysAgo, digest);
    }

    @Test
    void 인증은_세션과_번호에_묶이고_재발급으로_이전_도전을_대체한다() {
        authenticate(new OnboardingPrincipal(51L), AuthRoles.ONBOARDING);
        String number = request(51, null).phone();
        var issued = phone.issue(number);
        var replacement = phone.issue(number);
        assertThatThrownBy(() -> phone.confirm(number, issued.challengeId())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> phone.confirm(request(52, null).phone(), replacement.challengeId()))
                .isInstanceOf(BusinessException.class);
        authenticate(new OnboardingPrincipal(51L), AuthRoles.ONBOARDING);
        assertThatThrownBy(() -> phone.confirm(number, replacement.challengeId())).isInstanceOf(BusinessException.class);
        var last = phone.issue(number);
        when(octomo.exists(anyString(), anyString())).thenReturn(false);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(phone.confirm(number, last.challengeId())).isFalse();
        }
        assertThatThrownBy(() -> phone.confirm(number, last.challengeId()))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_LIMIT);
        assertThatThrownBy(() -> phone.issue(number))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_LIMIT);
        assertThatThrownBy(() -> onboarding.completeOnboarding(request(51, null)))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void 발급_횟수는_연락처를_정정하거나_토큰을_갱신해도_같은_계정에_합산한다() {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM signup_phone_rate_limit", Integer.class);
        authenticate(new OnboardingPrincipal(53L), AuthRoles.ONBOARDING);
        phone.issue(request(53, null).phone());
        authenticate(new OnboardingPrincipal(53L), AuthRoles.ONBOARDING);
        phone.issue(request(54, null).phone());
        byte[] actorBucket = policy.digest("actor-limit", "53");
        assertThat(jdbc.queryForObject("SELECT hits FROM signup_phone_rate_limit WHERE bucket=?", Integer.class, actorBucket))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_phone_rate_limit", Integer.class)).isEqualTo(before + 1);
    }

    @Test
    void 외부_조회가_성공해도_인증_유효기간이_끝나면_가입에_쓸_수_없다() {
        authenticate(new OnboardingPrincipal(61L), AuthRoles.ONBOARDING);
        var signup = request(61, null);
        var issued = phone.issue(signup.phone());
        assertThat(phone.confirm(signup.phone(), issued.challengeId())).isTrue();
        jdbc.update("UPDATE signup_phone_challenge SET expires_at=UTC_TIMESTAMP(6) WHERE challenge_id=?",
                issued.challengeId().toString());
        assertThatThrownBy(() -> onboarding.completeOnboarding(signup))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
    }

    @Test
    void 확인_전_5분이_지나면_만료되고_확인_후에는_5분이_지나도_같은_세션에서_한번만_가입한다() {
        authenticate(new OnboardingPrincipal(62L), AuthRoles.ONBOARDING);
        var signup = request(62, null);
        var stale = phone.issue(signup.phone());
        elapse(stale.challengeId(), 6);
        assertThatThrownBy(() -> phone.confirm(signup.phone(), stale.challengeId()))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);

        var issued = phone.issue(signup.phone());
        assertThat(phone.confirm(signup.phone(), issued.challengeId())).isTrue();
        elapse(issued.challengeId(), 6);
        assertThat(phone.confirm(signup.phone(), issued.challengeId())).isTrue();
        var otherNumber = new CompleteOnboardingRequest(signup.nickname(), signup.nameEng(), signup.birthDate(),
                request(63, null).phone(), signup.email(), null, null, null);
        assertThatThrownBy(() -> onboarding.completeOnboarding(otherNumber))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);

        long userId = onboarding.completeOnboarding(signup).userId();
        assertThat(users.findById(userId)).isPresent();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_phone_challenge WHERE challenge_id=?",
                Integer.class, issued.challengeId().toString())).isZero();
    }

    @Test
    void 확인한_인증도_재발급하거나_세션이_바뀌면_가입에_쓸_수_없다() {
        authenticate(new OnboardingPrincipal(64L), AuthRoles.ONBOARDING);
        var signup = request(64, null);
        prove(signup.phone());
        phone.issue(signup.phone());
        assertThatThrownBy(() -> onboarding.completeOnboarding(signup))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);

        prove(signup.phone());
        authenticate(new OnboardingPrincipal(64L), AuthRoles.ONBOARDING);
        assertThatThrownBy(() -> onboarding.completeOnboarding(signup))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
    }

    @Test
    void 확인한_인증을_두_트랜잭션이_동시에_소비해도_한_번만_성공한다() throws Exception {
        authenticate(new OnboardingPrincipal(65L), AuthRoles.ONBOARDING);
        String number = request(65, null).phone();
        prove(number);
        byte[] session = policy.digest("onboarding-session",
                (String) SecurityContextHolder.getContext().getAuthentication().getDetails());
        byte[] digest = policy.digest("reward-phone-v1", number);
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        Callable<Boolean> consume = () -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                transactions.executeWithoutResult(tx -> phoneStore.consume(session, digest));
                return true;
            } catch (BusinessException e) {
                assertThat(e.getErrorCode()).isEqualTo(UserErrorCode.PHONE_PROOF_REQUIRED);
                return false;
            }
        };
        try {
            var one = pool.submit(consume);
            var two = pool.submit(consume);
            assertThat(List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
    }

    /** 이 테스트의 인증 요청 시각을 지정한 분만큼 과거로 옮긴다. */
    private void elapse(java.util.UUID challengeId, int minutes) {
        jdbc.update("UPDATE signup_phone_challenge SET expires_at=expires_at - INTERVAL ? MINUTE WHERE challenge_id=?",
                minutes, challengeId.toString());
    }

    @Test
    void 동일_번호를_서로_다른_트랜잭션에서_동시에_선점해도_한_건만_통과한다() throws Exception {
        byte[] digest = policy.digest("reward-phone-v1", request(71, null).phone());
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        Callable<Boolean> claim = () -> {
            start.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> phoneStore.claimReward(digest, 71L));
        };
        try {
            var one = pool.submit(claim);
            var two = pool.submit(claim);
            assertThat(List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 기존_회원은_자기_연락처만_인증하고_보상은_생기지_않는다() {
        long owner = existing(81);
        long other = existing(82);
        authenticate(new MemberPrincipal(owner), AuthRoles.USER);
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
        assertThat(profiles.getMyInfo().phoneVerificationEnabled()).isTrue();
        var challenge = memberPhone.issue(null);
        authenticate(new MemberPrincipal(other), AuthRoles.USER);
        var otherChallenge = memberPhone.issue(null);
        assertThatThrownBy(() -> memberPhone.confirm(challenge.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
        assertThat(memberPhone.confirm(otherChallenge.challengeId(), null)).isTrue();
        authenticate(new MemberPrincipal(owner), AuthRoles.USER);
        when(octomo.exists(anyString(), anyString())).thenReturn(false, true);
        assertThat(memberPhone.confirm(challenge.challengeId(), null)).isFalse();
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
        assertThat(memberPhone.confirm(challenge.challengeId(), null)).isTrue();
        assertThat(memberPhone.confirm(challenge.challengeId(), null)).isTrue();
        assertThat(profiles.getMyInfo().phoneVerified()).isTrue();
        assertThat(points.getBalance(owner)).isZero();
    }

    @Test
    void 가입때_인증한_번호는_확인되고_번호를_바꾸면_변경_전에_발급한_요청은_되돌려도_쓸_수_없다() {
        var signup = request(83, null);
        authenticate(new OnboardingPrincipal(83L), AuthRoles.ONBOARDING);
        prove(signup.phone());
        long id = onboarding.completeOnboarding(signup).userId();
        authenticate(new MemberPrincipal(id), AuthRoles.USER);
        assertThat(profiles.getMyInfo().phoneVerified()).isTrue();
        var challenge = memberPhone.issue(null);
        // 닉네임만 바꿔도 users UPDATE가 같은 phone 값을 다시 쓰지만, 값이 그대로면 FK의 ON UPDATE SET NULL은 동작하지 않는다.
        assertThat(profiles.updateMyInfo(new UpdateMyInfoRequest("닉네임변경83", null, null, null, null, null))
                .phoneVerified()).isTrue();
        assertThat(changePhone(signup.phone()).phoneVerified()).isTrue();
        changePhone(request(84, null).phone());
        changePhone(signup.phone());
        assertThatThrownBy(() -> memberPhone.confirm(challenge.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
    }

    @Test
    void 문자_확인_중_프로필_번호가_변경되면_확인하던_요청으로는_새_번호를_인증하지_않는다() {
        long owner = existing(85);
        authenticate(new MemberPrincipal(owner), AuthRoles.USER);
        var challenge = memberPhone.issue(null);
        String next = request(86, null).phone();
        proveChange(next);
        when(octomo.exists(anyString(), anyString())).thenAnswer(call -> {
            profiles.updateMyInfo(new UpdateMyInfoRequest(null, null, null, next, null, null));
            return true;
        });
        assertThatThrownBy(() -> memberPhone.confirm(challenge.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        assertThat(profiles.getMyInfo().phone()).isEqualTo(next);
    }

    @Test
    void 이전_서버가_연락처를_수정해도_이전_인증을_재사용하지_않는다() {
        long owner = existing(87);
        authenticate(new MemberPrincipal(owner), AuthRoles.USER);
        var challenge = memberPhone.issue(null);
        assertThat(memberPhone.confirm(challenge.challengeId(), null)).isTrue();
        jdbc.update("UPDATE users SET phone = ? WHERE id = ?", "0212345678", owner);
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
        assertThatThrownBy(() -> memberPhone.issue(null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.UNSUPPORTED_MEMBER_PHONE);
        jdbc.update("UPDATE users SET phone = ? WHERE id = ?", request(87, null).phone(), owner);
        assertThatThrownBy(() -> memberPhone.confirm(challenge.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
    }

    @Test
    void 회원_인증_요청은_발급_5분_뒤_만료되고_재발급하면_이전_요청을_쓸_수_없다() {
        long owner = existing(88);
        authenticate(new MemberPrincipal(owner), AuthRoles.USER);
        var expired = memberPhone.issue(null);
        jdbc.update("UPDATE signup_phone_challenge SET expires_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE challenge_id=?",
                expired.challengeId().toString());
        assertThatThrownBy(() -> memberPhone.confirm(expired.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);

        var replaced = memberPhone.issue(null);
        var latest = memberPhone.issue(null);
        assertThatThrownBy(() -> memberPhone.confirm(replaced.challengeId(), null))
                .hasFieldOrPropertyWithValue("errorCode", UserErrorCode.PHONE_PROOF_REQUIRED);
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
        assertThat(memberPhone.confirm(latest.challengeId(), null)).isTrue();
        assertThat(profiles.getMyInfo().phoneVerified()).isTrue();
    }

    @Test
    void 인증한_회원이_탈퇴하면_인증이_해제되고_같은_번호로_재가입하면_새로_인증한다() {
        var signup = request(89, null);
        authenticate(new OnboardingPrincipal(89L), AuthRoles.ONBOARDING);
        prove(signup.phone());
        long first = onboarding.completeOnboarding(signup).userId();
        transactions.executeWithoutResult(tx -> {
            users.findByIdForUpdate(first).orElseThrow().withdraw();
            phoneStore.releaseOnWithdrawal(first);
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_phone_verification WHERE phone=?",
                Integer.class, signup.phone())).isZero();

        long rejoined = existing(89);
        authenticate(new MemberPrincipal(rejoined), AuthRoles.USER);
        assertThat(profiles.getMyInfo().phoneVerified()).isFalse();
    }

    /** 새 번호를 인증한 뒤 저장한다. 저장된 번호와 같으면 인증 없이 그대로 저장한다. */
    private MyInfoResponse changePhone(String number) {
        if (!number.equals(profiles.getMyInfo().phone())) {
            proveChange(number);
        }
        return profiles.updateMyInfo(new UpdateMyInfoRequest(null, null, null, number, null, null));
    }

    private void proveChange(String number) {
        var issued = memberPhone.issue(number);
        assertThat(memberPhone.confirm(issued.challengeId(), number)).isTrue();
    }

    private long existing(long id) {
        var request = request(id, null);
        return users.saveAndFlush(User.onboard(request.nickname(), null, request.birthDate(), request.phone(),
                request.email(), null)).getId();
    }

    private CompleteOnboardingRequest request(long id, String code) {
        return new CompleteOnboardingRequest("friend" + id, "FRIEND", LocalDate.of(2000, 1, 1),
                "010%08d".formatted(id), "friend" + id + "@example.test", null, null, code);
    }

    private void authenticate(Object principal, String role) {
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(role)));
        authentication.setDetails(java.util.UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
