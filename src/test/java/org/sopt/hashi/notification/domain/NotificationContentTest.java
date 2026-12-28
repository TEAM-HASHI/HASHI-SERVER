package org.sopt.hashi.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class NotificationContentTest {

    private static final long RESERVATION_ID = 12L;
    private static final String RESTAURANT = "하시 스시";
    private static final LocalDateTime VISIT_AT = LocalDateTime.of(2026, 11, 12, 20, 0);
    /** 한국 시각 12월 3일 오후 2시. */
    private static final Instant DEADLINE = Instant.parse("2026-12-03T05:00:00Z");

    @Test
    void 고정_문구_유형은_명세의_제목과_본문을_쓴다() {
        assertContent(NotificationContent.reservationRequested(RESERVATION_ID),
                "예약 요청이 접수되었어요", "예약이 확정되면 다시 알려드릴게요.");
        assertContent(NotificationContent.reservationUnavailable(RESERVATION_ID),
                "요청하신 예약은 진행이 어려워요", "다른 시간으로 다시 요청하거나 추천 식당을 확인해 보세요.");
        assertContent(NotificationContent.visitReminder(RESERVATION_ID),
                "내일은 식당 방문일이에요!", "방문 전 예약 정보를 다시 확인해 주세요.");
        assertContent(NotificationContent.reservationCanceledByUser(RESERVATION_ID),
                "요청하신 예약이 취소되었어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
        assertContent(NotificationContent.reservationCanceledByRestaurant(RESERVATION_ID),
                "식당 사정으로 예약이 취소됐어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
        assertContent(NotificationContent.reservationPaymentExpired(RESERVATION_ID),
                "입금 기한이 지나 예약이 취소됐어요", "취소 내역은 내 예약에서 확인할 수 있어요.");
        assertContent(NotificationContent.reviewRequested(RESERVATION_ID),
                "식사는 어떠셨나요?", "리뷰를 작성하고 포인트 500P를 받아가세요.");
        assertContent(NotificationContent.pointRewarded(5L),
                "포인트 지급이 완료되었어요", "다음 예약에서 사용해보세요!");
    }

    @Test
    void 식당명이_들어가는_유형은_본문_앞에_식당명을_대괄호로_붙인다() {
        assertContent(NotificationContent.reservationRerequested(RESERVATION_ID, RESTAURANT, VISIT_AT),
                "새 시간으로 예약 요청이 접수됐어요", "[하시 스시] 11월 12일 오후 8시");
        assertContent(NotificationContent.reservationContacting(RESERVATION_ID, RESTAURANT),
                "식당에 예약을 확인해보고 있어요", "[하시 스시] 예약 가능 여부를 확인 중이에요.");
        assertContent(NotificationContent.reservationConfirmed(RESERVATION_ID, RESTAURANT, VISIT_AT),
                "입금이 확인되어 예약이 확정됐어요", "[하시 스시] 11월 12일 오후 8시");
        assertContent(NotificationContent.alternativeReservationFailed(RESERVATION_ID, RESTAURANT),
                "예약에 실패했어요", "[하시 스시] 요청하신 식당에 예약을 시도했지만, 예약이 어려워요");
    }

    @Test
    void 식당명이_없으면_만들_수_없다() {
        for (String invalid : Arrays.asList(null, "", "  ")) {
            assertThatThrownBy(() -> NotificationContent.reservationContacting(RESERVATION_ID, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void 방문_일시는_넘긴_일본_시각_그대로_쓰고_정각이_아니면_분까지_쓴다() {
        assertThat(visitBody(LocalDateTime.of(2026, 10, 28, 19, 0))).isEqualTo("[하시 스시] 10월 28일 오후 7시");
        assertThat(visitBody(LocalDateTime.of(2026, 10, 28, 19, 30))).isEqualTo("[하시 스시] 10월 28일 오후 7시 30분");
        assertThat(visitBody(LocalDateTime.of(2026, 1, 5, 11, 5))).isEqualTo("[하시 스시] 1월 5일 오전 11시 5분");
    }

    @Test
    void 낮_12시는_오후_12시로_자정은_오전_12시로_쓴다() {
        assertThat(visitBody(LocalDateTime.of(2026, 10, 28, 12, 0))).isEqualTo("[하시 스시] 10월 28일 오후 12시");
        assertThat(visitBody(LocalDateTime.of(2026, 10, 28, 0, 30))).isEqualTo("[하시 스시] 10월 28일 오전 12시 30분");
    }

    @Test
    void 입금_기한은_한국_시각의_날짜로_쓴다() {
        assertContent(NotificationContent.paymentRequested(RESERVATION_ID, RESTAURANT, DEADLINE),
                "예약이 가능해요. 수수료를 입금해 주세요", "[하시 스시] 12월 3일 오후 2시까지 입금해 주세요.");
        assertContent(NotificationContent.paymentDeadlineReminder(RESERVATION_ID, RESTAURANT, DEADLINE),
                "입금 기한이 3시간 남았어요", "[하시 스시] 12월 3일 오후 2시까지 입금해 주세요.");
    }

    @Test
    void 입금_기한이_UTC로는_전날이어도_한국_날짜로_쓴다() {
        Instant lateUtc = Instant.parse("2026-12-02T16:30:00Z");

        assertThat(NotificationContent.paymentRequested(RESERVATION_ID, RESTAURANT, lateUtc).body())
                .isEqualTo("[하시 스시] 12월 3일 오전 1시 30분까지 입금해 주세요.");
    }

    @Test
    void 현금_환불액이_있으면_포인트_사용과_무관하게_환불_금액을_안내한다() {
        assertContent(NotificationContent.refundCompleted(RESERVATION_ID, 4_000, 0),
                "예약 수수료 4,000원이 환불됐어요", "입금하신 계좌로 보내드렸어요.");
        assertContent(NotificationContent.refundCompleted(RESERVATION_ID, 3_500, 500),
                "예약 수수료 3,500원이 환불됐어요", "입금하신 계좌로 보내드렸어요.");
    }

    @Test
    void 현금_환불_없이_포인트만_돌려줬으면_포인트_반환으로_안내한다() {
        NotificationContent content = NotificationContent.refundCompleted(RESERVATION_ID, 0, 4_000);

        assertContent(content, "사용한 포인트가 반환됐어요", "예약에 사용한 4,000P를 돌려드렸어요.");
        assertThat(content.type()).isEqualTo(NotificationType.REFUND_COMPLETED);
    }

    @Test
    void 현금_환불과_포인트_반환은_사건_키가_달라_한_예약에서_둘_다_알릴_수_있다() {
        NotificationContent cash = NotificationContent.refundCompleted(RESERVATION_ID, 3_000, 0);
        NotificationContent point = NotificationContent.refundCompleted(RESERVATION_ID, 0, 1_000);

        assertThat(cash.dedupKey()).isEqualTo("REFUND_COMPLETED:" + RESERVATION_ID + ":CASH");
        // 포인트 반환은 이미 저장된 알림과 같은 키를 유지한다
        assertThat(point.dedupKey()).isEqualTo("REFUND_COMPLETED:" + RESERVATION_ID);
        assertThat(cash.targetId()).isEqualTo(point.targetId()).isEqualTo(RESERVATION_ID);
    }

    @Test
    void 환불_금액과_반환_포인트가_모두_없거나_음수면_만들_수_없다() {
        assertThatThrownBy(() -> NotificationContent.refundCompleted(RESERVATION_ID, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NotificationContent.refundCompleted(RESERVATION_ID, -1, 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NotificationContent.refundCompleted(RESERVATION_ID, 4_000, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 예약_알림은_예약을_대상으로_하고_사건_키는_유형과_예약_ID다() {
        NotificationContent content = NotificationContent.reservationContacting(RESERVATION_ID, RESTAURANT);

        assertThat(content.type()).isEqualTo(NotificationType.RESERVATION_CONTACTING);
        assertThat(content.targetId()).isEqualTo(RESERVATION_ID);
        assertThat(content.dedupKey()).isEqualTo("RESERVATION_CONTACTING:12");
    }

    @Test
    void 같은_예약의_같은_유형은_사건_키가_같고_다른_예약이나_유형은_다르다() {
        String key = NotificationContent.reservationContacting(RESERVATION_ID, RESTAURANT).dedupKey();

        assertThat(NotificationContent.reservationContacting(RESERVATION_ID, "이름이 바뀐 식당").dedupKey())
                .isEqualTo(key);
        assertThat(NotificationContent.reservationContacting(13L, RESTAURANT).dedupKey()).isNotEqualTo(key);
        assertThat(NotificationContent.reservationRequested(RESERVATION_ID).dedupKey()).isNotEqualTo(key);
    }

    @Test
    void 포인트_지급은_대상_없이_리뷰_한_건에_한_번만_보낸다() {
        NotificationContent content = NotificationContent.pointRewarded(5L);

        assertThat(content.targetId()).isNull();
        assertThat(content.dedupKey()).isEqualTo("POINT_REWARDED:5");
    }

    @Test
    void 모든_유형의_내용은_알림으로_저장할_수_있는_형식이다() {
        // 어디든 예약 식당명 입력 상한(200자, 작업 08)이 가장 긴 식당명이다
        List<NotificationContent> contents = allContents("가".repeat(200));

        assertThat(contents).extracting(NotificationContent::type)
                .containsExactlyInAnyOrderElementsOf(EnumSet.allOf(NotificationType.class));
        assertThat(contents).allSatisfy(content -> assertThatCode(() -> Notification.create(
                7L, content.type(), content.title(), content.body(), content.targetId(), content.dedupKey()))
                .doesNotThrowAnyException());
    }

    private static List<NotificationContent> allContents(String restaurantName) {
        long id = Long.MAX_VALUE;
        return List.of(
                NotificationContent.reservationRequested(id),
                NotificationContent.reservationRerequested(id, restaurantName, VISIT_AT),
                NotificationContent.reservationContacting(id, restaurantName),
                NotificationContent.paymentRequested(id, restaurantName, DEADLINE),
                NotificationContent.paymentDeadlineReminder(id, restaurantName, DEADLINE),
                NotificationContent.refundCompleted(id, 4_000, 0),
                NotificationContent.reservationConfirmed(id, restaurantName, VISIT_AT),
                NotificationContent.reservationUnavailable(id),
                NotificationContent.alternativeReservationFailed(id, restaurantName),
                NotificationContent.visitReminder(id),
                NotificationContent.reservationCanceledByUser(id),
                NotificationContent.reservationCanceledByRestaurant(id),
                NotificationContent.reservationPaymentExpired(id),
                NotificationContent.reviewRequested(id),
                NotificationContent.pointRewarded(id));
    }

    private static String visitBody(LocalDateTime visitAt) {
        return NotificationContent.reservationConfirmed(RESERVATION_ID, RESTAURANT, visitAt).body();
    }

    private static void assertContent(NotificationContent content, String title, String body) {
        assertThat(content.title()).isEqualTo(title);
        assertThat(content.body()).isEqualTo(body);
    }
}
