package org.sopt.hashi.review.service;

import java.util.Set;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.user.UserPort;
import org.springframework.stereotype.Component;

/**
 * 공개 리뷰 조회의 조회자 기준. 리뷰 목록·사진 탭·사진 상세가 같은 차단 규칙을 쓰도록 한 곳에 둔다.
 * 비회원이거나 회원 토큰이 아니면 조회자 없음(차단 제외 없음)으로 본다.
 */
@Component
public class ReviewViewerScope {

    private final CurrentUserProvider currentUserProvider;
    private final UserPort userPort;

    public ReviewViewerScope(CurrentUserProvider currentUserProvider, UserPort userPort) {
        this.currentUserProvider = currentUserProvider;
        this.userPort = userPort;
    }

    public Viewer current() {
        if (!currentUserProvider.isAuthenticatedUser()) {
            return Viewer.ANONYMOUS;
        }
        Long viewerId = currentUserProvider.currentUserId();
        return new Viewer(viewerId, userPort.findBlockRelatedUserIds(viewerId));
    }

    /**
     * @param id              조회자 회원 ID. 비회원이면 null
     * @param hiddenAuthorIds 조회자가 차단했거나 조회자를 차단한 작성자. 이 작성자의 리뷰와 리뷰 사진은 보이지 않는다
     */
    public record Viewer(Long id, Set<Long> hiddenAuthorIds) {

        public static final Viewer ANONYMOUS = new Viewer(null, Set.of());

        public Viewer {
            hiddenAuthorIds = hiddenAuthorIds == null ? Set.of() : Set.copyOf(hiddenAuthorIds);
        }

        public boolean isMember() {
            return id != null;
        }

        public boolean canSee(Long authorId) {
            return !hiddenAuthorIds.contains(authorId);
        }
    }
}
