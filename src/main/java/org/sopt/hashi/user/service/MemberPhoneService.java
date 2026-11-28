package org.sopt.hashi.user.service;

import java.util.UUID;
import java.util.regex.Pattern;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.domain.UserRepository.PhoneContact;
import org.sopt.hashi.user.dto.SignupPhoneChallengeResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MemberPhoneService {
    private static final Pattern MOBILE = Pattern.compile("010[0-9]{8}");

    private final CurrentUserProvider currentUser;
    private final UserRepository users;
    private final SignupPhonePolicy policy;
    private final PhoneChallengeService challenges;
    private final TransactionTemplate transactions;

    MemberPhoneService(CurrentUserProvider currentUser, UserRepository users, SignupPhonePolicy policy,
                       PhoneChallengeService challenges, TransactionTemplate transactions) {
        this.currentUser = currentUser;
        this.users = users;
        this.policy = policy;
        this.challenges = challenges;
        this.transactions = transactions;
    }

    public SignupPhoneChallengeResponse issue() {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        PhoneContact contact = contact(id);
        return challenges.issue(policy.digest("member-phone-limit", id.toString()), context(id, contact), contact.getPhone());
    }

    public boolean confirm(UUID challengeId) {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        PhoneContact contact = contact(id);
        if (!challenges.confirm(context(id, contact), contact.getPhone(), challengeId)) {
            return false;
        }

        // 문자 확인 중 프로필을 수정하거나 탈퇴할 수 있다. 저장 직전에 현재 연락처를 잠그고 확인한다.
        transactions.executeWithoutResult(tx -> {
            var user = users.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
            if (user.getPhoneRevision() != contact.getPhoneRevision() || !user.getPhone().equals(contact.getPhone())) {
                throw new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED);
            }
            user.verifyPhone();
        });
        return true;
    }

    private PhoneContact contact(Long id) {
        var contact = users.findPhoneContactByIdAndDeletedFalse(id)
                .orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        if (!MOBILE.matcher(contact.getPhone()).matches()) {
            throw new BusinessException(UserErrorCode.UNSUPPORTED_MEMBER_PHONE);
        }
        return contact;
    }

    private byte[] context(Long id, PhoneContact contact) {
        return policy.digest("member-phone", id + ":" + contact.getPhoneRevision());
    }
}
