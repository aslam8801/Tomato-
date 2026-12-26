package com.tomato.live.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "idempotency_keys", uniqueConstraints = {
        @UniqueConstraint(name = "uk_idempotency_customer_key", columnNames = {"customer_id", "request_key"})
})
public class IdempotencyKeyEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false, length = 36)
    private String customerId;

    @Column(name = "request_key", nullable = false, length = 255)
    private String key;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    protected IdempotencyKeyEntity() {
    }

    public IdempotencyKeyEntity(String customerId, String key, String orderId) {
        this.customerId = customerId;
        this.key = key;
        this.orderId = orderId;
    }

    public String orderId() {
        return orderId;
    }
}
