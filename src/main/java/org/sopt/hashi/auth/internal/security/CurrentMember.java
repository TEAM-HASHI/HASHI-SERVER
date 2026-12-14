package org.sopt.hashi.auth.internal.security;

import java.util.Optional;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

final class CurrentMember {

    private CurrentMember() { }

    static Optional<MemberPrincipal> find() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // 정식 로그인 회원만 인정한다 — 익명(anonymousUser)·온보딩(OnboardingPrincipal)은 principal 타입으로,
        // 어드민은 권한(ROLE_ADMIN)으로 걸러진다. 어드민 토큰도 MemberPrincipal을 쓰므로 타입만 보면 adminId가
        // userId로 오인되어 회원 전용 조회(좋아요 여부 등)가 남의 데이터를 볼 수 있다.
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof MemberPrincipal member
                && hasUserRole(authentication)) {
            return Optional.of(member);
        }
        return Optional.empty();
    }

    private static boolean hasUserRole(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> AuthRoles.USER.equals(authority.getAuthority()));
    }
}
