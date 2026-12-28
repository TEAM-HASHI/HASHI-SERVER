package org.sopt.hashi.reservation.internal.notification;

import org.sopt.hashi.reservation.event.ReservationRequestedEvent;
import org.sopt.hashi.shared.event.PublicationDelivery;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionalEventListener;

class ReservationNotificationListener {

    private static final String SLACK = "reservation-requested-slack-v1";
    private static final String DISCORD = "reservation-requested-discord-v1";

    private final ReservationWebhookSender sender;
    private final PublicationDelivery delivery;

    ReservationNotificationListener(ReservationWebhookSender sender, PublicationDelivery delivery) {
        this.sender = sender;
        this.delivery = delivery;
    }

    @Async(ReservationNotificationConfig.SLACK_EXECUTOR)
    @TransactionalEventListener(id = SLACK)
    public void notifySlack(ReservationRequestedEvent event) {
        delivery.deliver(event, SLACK, () -> sender.sendSlack(event));
    }

    @Async(ReservationNotificationConfig.DISCORD_EXECUTOR)
    @TransactionalEventListener(id = DISCORD)
    public void notifyDiscord(ReservationRequestedEvent event) {
        delivery.deliver(event, DISCORD, () -> sender.sendDiscord(event));
    }
}
