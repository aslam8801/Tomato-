package com.tomato.live.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "processed_payment_events")
public class ProcessedPaymentEventEntity {
    @Id
    @Column(name = "event_id", length = 255)
    private String eventId;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(nullable = false, length = 20)
    private String result;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected ProcessedPaymentEventEntity() {
    }

    public ProcessedPaymentEventEntity(String eventId, String orderId, String result) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.result = result;
        this.processedAt = Instant.now();
    }
}
