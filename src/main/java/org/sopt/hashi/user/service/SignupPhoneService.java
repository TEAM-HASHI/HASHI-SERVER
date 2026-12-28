package org.sopt.hashi.user.service;

import java.util.UUID;
import org.sopt.hashi.auth.AuthAccountPort;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.SignupPhoneStore;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.springframework.stereotype.Service;

@Service
public class SignupPhoneService {
    private final SignupPhonePolicy policy;
    private final AuthAccountPort auth;
    private final CurrentActorProvider actors;
    private final SignupPhoneStore store;
    private final PhoneChallengeService challenges;

    public SignupPhoneService(SignupPhonePolicy policy, AuthAccountPort auth, CurrentActorProvider actors,
                              SignupPhoneStore store, PhoneChallengeService challenges) {
        this.policy = policy;
        this.auth = auth;
        this.actors = actors;
        this.store = store;
        this.challenges = challenges;
    }

    public SignupPhoneChallengeResponse issue(String phone) {
        requireEnabled();
        return challenges.issue(policy.digest("actor-limit", actors.currentActor().subjectId().toString()), session(), phone);
    }

    public boolean confirm(String phone, UUID challenge) {
        requireEnabled();
        return challenges.confirm(session(), phone, challenge);
    }

    byte[] consumeForSignup(String phone, boolean hasInvite) {
        if (!policy.enabled) {
            if (auth.isAppOnboarding()) {
                throw new BusinessException(UserErrorCode.PHONE_PROOF_UNAVAILABLE);
            }
            if (hasInvite) {
                throw new BusinessException(UserErrorCode.INVITE_REWARD_UNAVAILABLE);
            }
            return null;
        }
        byte[] digest = challenges.phoneDigest(phone);
        store.consume(session(), digest);
        return digest;
    }

    boolean claimReward(byte[] verifiedPhone, long userId) {
        return verifiedPhone != null && store.claimReward(verifiedPhone, userId);
    }

    private byte[] session() {
        return policy.digest("onboarding-session", auth.onboardingSessionId());
    }

    private void requireEnabled() {
        if (!policy.enabled) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_UNAVAILABLE);
        }
    }
}
