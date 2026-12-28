package org.sopt.hashi.shared.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.sopt.testsupport.MySqlSchema;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.modulith.events.core.PublicationTargetIdentifier;
import org.springframework.modulith.events.core.TargetEventPublication;

class PublicationDeliveryMySqlTest {

    @Test
    void 이전_발행도_하나만_선점하고_만료된_작업의_실패가_새_선점을_풀지_않는다(
            @MySqlSchema DataSource database) throws Exception {
        Flyway.configure().dataSource(database).target("69").load().migrate();
        var jdbc = new JdbcTemplate(database);
        var target = PublicationTargetIdentifier.of("slack");
        var pending = TargetEventPublication.of("request", target);
        jdbc.update("""
                INSERT INTO event_publication (id, publication_date, listener_id, serialized_event, event_type)
                VALUES (UUID_TO_BIN(?), UTC_TIMESTAMP(6), 'slack', 'request', 'java.lang.String')
                """, pending.getIdentifier().toString());
        Flyway.configure().dataSource(database).load().migrate();

        var publications = mock(EventPublicationRepository.class);
        when(publications.findIncompletePublicationsByEventAndTargetIdentifier("request", target))
                .thenReturn(Optional.of(pending));
        var first = new PublicationDelivery(publications, jdbc);
        var second = new PublicationDelivery(publications, new JdbcTemplate(database));
        var sending = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var timeout = new IllegalStateException("timeout");

        try (var executor = Executors.newSingleThreadExecutor()) {
            var owner = executor.submit(() -> first.deliver("request", "slack", () -> {
                sending.countDown();
                try {
                    assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                throw timeout;
            }));
            try {
                assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> second.deliver("request", "slack", () -> fail("발송 중 재선점")))
                        .isInstanceOf(PublicationDelivery.AlreadyClaimed.class);
                jdbc.update("UPDATE event_publication SET delivery_until = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND");
                second.deliver("request", "slack", attempts::incrementAndGet);
            } finally {
                finish.countDown();
            }
            assertThatThrownBy(() -> owner.get(5, TimeUnit.SECONDS)).hasCause(timeout);
        }
        assertThatThrownBy(() -> first.deliver("request", "slack", attempts::incrementAndGet))
                .isInstanceOf(PublicationDelivery.AlreadyClaimed.class);
        assertThat(attempts).hasValue(1);
    }
}
