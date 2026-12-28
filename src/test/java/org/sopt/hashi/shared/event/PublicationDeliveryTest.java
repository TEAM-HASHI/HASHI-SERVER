package org.sopt.hashi.shared.event;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.modulith.events.core.PublicationTargetIdentifier;
import org.springframework.modulith.events.core.TargetEventPublication;

class PublicationDeliveryTest {

    private final EventPublicationRepository publications = mock(EventPublicationRepository.class);
    private final PublicationDelivery delivery = new PublicationDelivery(publications, mock(JdbcTemplate.class));
    private final PublicationTargetIdentifier target = PublicationTargetIdentifier.of("slack");

    @Test
    void 실행을_기다리는_동안_완료된_발행은_다시_보내지_않는다() {
        when(publications.findIncompletePublicationsByEventAndTargetIdentifier("request", target))
                .thenReturn(Optional.empty());

        delivery.deliver("request", "slack", () -> fail("이미 완료된 발송"));
    }

    @Test
    void 선점하지_못한_리스너는_다른_서버의_발행을_완료_처리하지_않는다() {
        when(publications.findIncompletePublicationsByEventAndTargetIdentifier("request", target))
                .thenReturn(Optional.of(TargetEventPublication.of("request", target)));

        assertThatThrownBy(() -> delivery.deliver("request", "slack", () -> fail("중복 발송")))
                .isInstanceOf(PublicationDelivery.AlreadyClaimed.class);
    }

    @Test
    void 발행_조회_장애는_전송하지_않고_재시도할_수_있도록_전파한다() {
        var unavailable = new DataAccessResourceFailureException("offline");
        when(publications.findIncompletePublicationsByEventAndTargetIdentifier("request", target))
                .thenThrow(unavailable);

        assertThatThrownBy(() -> delivery.deliver("request", "slack", () -> fail("미확인 발송")))
                .isSameAs(unavailable);
    }
}
