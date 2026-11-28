package org.sopt.hashi.user.service;

import java.util.UUID;
import java.util.regex.Pattern;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.MemberPhoneVerification;
import org.sopt.hashi.user.domain.MemberPhoneVerificationRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MemberPhoneService {
    private static final Pattern MOBILE = Pattern.compile("010[0-9]{8}");

    private final CurrentUserProvider currentUser;
    private final UserRepository users;
    private final MemberPhoneVerificationRepository verifications;
    private final SignupPhonePolicy policy;
    private final PhoneChallengeService challenges;
    private final TransactionTemplate transactions;

    MemberPhoneService(CurrentUserProvider currentUser, UserRepository users, MemberPhoneVerificationRepository verifications,
                       SignupPhonePolicy policy, PhoneChallengeService challenges, TransactionTemplate transactions) {
        this.currentUser = currentUser;
        this.users = users;
        this.verifications = verifications;
        this.policy = policy;
        this.challenges = challenges;
        this.transactions = transactions;
    }

    @Transactional
    public SignupPhoneChallengeResponse issue() {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        var user = users.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        String phone = user.getPhone();
        requireMobile(phone);
        var binding = verifications.findByPhone(phone)
                .orElseGet(() -> verifications.save(new MemberPhoneVerification(phone)));
        return challenges.issue(policy.digest("member-phone-limit", id.toString()), context(id, binding.getId()), phone);
    }

    public boolean confirm(UUID challengeId) {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        String phone = users.findActivePhone(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        requireMobile(phone);
        Long bindingId = verifications.findBindingId(phone)
                .orElseThrow(() -> new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED));
        if (!challenges.confirm(context(id, bindingId), phone, challengeId)) {
            return false;
        }

        // 문자 확인 중 프로필을 수정하거나 탈퇴할 수 있다. 저장 직전에 현재 연락처를 잠그고 확인한다.
        transactions.executeWithoutResult(tx -> {
            var user = users.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
            var binding = verifications.findByPhone(user.getPhone()).filter(v -> v.getId().equals(bindingId))
                    .orElseThrow(() -> new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED));
            binding.verify();
        });
        return true;
    }

    private void requireMobile(String phone) {
        if (!MOBILE.matcher(phone).matches()) {
            throw new BusinessException(UserErrorCode.UNSUPPORTED_MEMBER_PHONE);
        }
    }

    private byte[] context(Long id, Long bindingId) {
        return policy.digest("member-phone", id + ":" + bindingId);
    }
}
