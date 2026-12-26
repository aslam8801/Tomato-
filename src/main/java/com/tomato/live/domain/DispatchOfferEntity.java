package com.tomato.live.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "dispatch_offers")
public class DispatchOfferEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "rider_id", nullable = false, length = 36)
    private String riderId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean active;

    protected DispatchOfferEntity() {
    }

    public DispatchOfferEntity(String id, String orderId, String riderId, Instant expiresAt) {
        this.id = id;
        this.orderId = orderId;
        this.riderId = riderId;
        this.expiresAt = expiresAt;
        this.active = true;
    }

    public String id() {
        return id;
    }

    public String orderId() {
        return orderId;
    }

    public String riderId() {
        return riderId;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public boolean active() {
        return active;
    }

    public void deactivate() {
        active = false;
    }
}
