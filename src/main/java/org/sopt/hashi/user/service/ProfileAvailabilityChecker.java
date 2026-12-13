package org.sopt.hashi.user.service;

import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.domain.User;
import org.sopt.hashi.user.domain.UserRepository;
import org.springframework.stereotype.Component;

/**
 * 닉네임·이메일·연락처 유니크 검사의 단일 구현 — 온보딩 가입, 중복 확인 API, 내 정보 수정이 함께 쓴다.
 * excludedUserId가 있으면 그 회원 자신의 값은 중복으로 보지 않는다(수정 화면과 회원의 중복 확인).
 * 탈퇴 자리값 접두어·익명 닉네임 후보(REVIEW_POLICY §3 — 탈퇴 회원과 혼동 방지)와 탈퇴 자리값 이메일 도메인도
 * 사용할 수 없다. 닉네임 예약어는 일반 중복과 다른 필드 오류로 안내한다.
 * 사전 검사라 저장 시점 경합은 막지 못하며, 유니크 제약이 최종 방어한다.
 */
@Component
class ProfileAvailabilityChecker {

    private final UserRepository userRepository;

    ProfileAvailabilityChecker(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    UserErrorCode nicknameError(String nickname, Long excludedUserId) {
        if (User.isReservedNickname(nickname)) {
            return UserErrorCode.RESERVED_NICKNAME;
        }
        boolean taken = excludedUserId == null ? userRepository.existsByNickname(nickname)
                : userRepository.existsByNicknameAndIdNot(nickname, excludedUserId);
        return taken ? UserErrorCode.DUPLICATE_NICKNAME : null;
    }

    boolean isEmailAvailable(String email, Long excludedUserId) {
        if (User.isReservedEmail(email)) {
            return false;
        }
        return excludedUserId == null
                ? !userRepository.existsByEmail(email)
                : !userRepository.existsByEmailAndIdNot(email, excludedUserId);
    }

    boolean isPhoneAvailable(String phone, Long excludedUserId) {
        return excludedUserId == null
                ? !userRepository.existsByPhone(phone)
                : !userRepository.existsByPhoneAndIdNot(phone, excludedUserId);
    }

    /** 번호 중복 안내는 화면마다 다르다 — 제외할 회원이 없는 가입은 기존 가입 방법 안내, 회원의 수정은 사용 중 안내. */
    static UserErrorCode duplicatePhone(Long excludedUserId) {
        return excludedUserId == null ? UserErrorCode.DUPLICATE_PHONE : UserErrorCode.DUPLICATE_MEMBER_PHONE;
    }

    /** 전달된(null 아닌) 값만 검사해 첫 번째 중복 필드의 에러로 거절한다 — 닉네임·이메일·연락처 순. */
    void requireAvailable(String nickname, String email, String phone, Long excludedUserId) {
        UserErrorCode nicknameError = nickname == null ? null : nicknameError(nickname, excludedUserId);
        if (nicknameError != null) {
            throw new BusinessException(nicknameError);
        }
        if (email != null && !isEmailAvailable(email, excludedUserId)) {
            throw new BusinessException(UserErrorCode.DUPLICATE_EMAIL);
        }
        if (phone != null && !isPhoneAvailable(phone, excludedUserId)) {
            throw new BusinessException(duplicatePhone(excludedUserId));
        }
    }
}
