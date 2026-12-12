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
import org.springframework.transaction.annotation.Isolation;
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
    private final PhoneChangeProof changes;

    MemberPhoneService(CurrentUserProvider currentUser, UserRepository users, MemberPhoneVerificationRepository verifications,
                       SignupPhonePolicy policy, PhoneChallengeService challenges, TransactionTemplate transactions,
                       PhoneChangeProof changes) {
        this.currentUser = currentUser;
        this.users = users;
        this.verifications = verifications;
        this.policy = policy;
        this.challenges = challenges;
        this.transactions = transactions;
        this.changes = changes;
    }

    /**
     * requestedPhone이 없거나 저장된 번호와 같으면 저장된 번호를 인증한다. 다르면 변경할 새 번호의 인증을 발급하고,
     * 프로필 번호는 내 정보 저장이 그 인증을 사용할 때까지 그대로 둔다. 저장된 번호로 발급하면 앞서 받은 새 번호 인증은 사라진다.
     * READ_COMMITTED로 실행해, 지울 새 번호 인증이 없는 회원의 발급이 인증 요청 테이블에 갭 잠금을 남기지 않게 한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SignupPhoneChallengeResponse issue(String requestedPhone) {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        var user = users.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        String phone = user.getPhone();
        if (requestedPhone != null && !requestedPhone.equals(phone)) {
            return changes.issue(id, requestedPhone);
        }
        requireMobile(phone);
        var binding = verifications.findByPhone(phone)
                .orElseGet(() -> verifications.save(new MemberPhoneVerification(phone)));
        var issued = challenges.issue(changes.issueLimit(id), context(id, binding.getId()), phone);
        // 발급 한도 초과 등으로 발급이 실패하면 여기에 오지 않으므로 새 번호 인증은 그대로 남는다.
        changes.discard(id);
        return issued;
    }

    /** requestedPhone은 발급할 때 보낸 값이다. 저장된 번호와 다르면 새 번호의 인증만 확인하고 프로필과 인증 상태는 바꾸지 않는다. */
    public boolean confirm(UUID challengeId, String requestedPhone) {
        policy.requireMemberEnabled();
        Long id = currentUser.currentUserId();
        String phone = users.findActivePhone(id).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        if (requestedPhone != null && !requestedPhone.equals(phone)) {
            return changes.confirm(id, requestedPhone, challengeId);
        }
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
