package org.sopt.hashi.review;

import java.util.Collection;
import java.util.Set;

/**
 * review 모듈의 공개 포트 — 타 도메인(notification)이 리뷰 작성 여부를 확인할 때 쓰는 계약.
 * 의존 모듈은 review 내부(엔티티·Repository·서비스)가 아니라 이 포트에만 코딩한다.
 */
public interface ReviewPort {

    /**
     * 주어진 예약 가운데 리뷰를 쓴 적이 있는 예약의 ID. 지운 리뷰도 포함한다 — 한 예약에는 리뷰를 한 번만 쓸 수 있어
     * 지운 뒤에도 다시 쓸 수 없다.
     */
    Set<Long> findReviewedReservationIds(Collection<Long> reservationIds);
}
