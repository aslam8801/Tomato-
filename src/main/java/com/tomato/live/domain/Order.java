package com.tomato.live.domain;

import com.tomato.live.domain.ApiModels.Coordinates;
import com.tomato.live.domain.ApiModels.OrderStatus;
import com.tomato.live.domain.ApiModels.OrderResponse;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "tomato_orders")
public class Order {
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "customer_id", nullable = false, length = 36)
    private String customerId;

    @Column(name = "restaurant_id", nullable = false, length = 36)
    private String restaurantId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal total;

    @Column(name = "pickup_lat")
    private Double pickupLat;

    @Column(name = "pickup_lng")
    private Double pickupLng;

    @Column(name = "dropoff_lat", nullable = false)
    private double dropoffLat;

    @Column(name = "dropoff_lng", nullable = false)
    private double dropoffLng;

    @Column(name = "item_count", nullable = false)
    private int itemCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OrderStatus status;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "rider_id", length = 36)
    private String riderId;

    protected Order() {
    }

    public Order(String id, String customerId, String restaurantId, BigDecimal total,
                 Coordinates pickup, Coordinates dropoff, int itemCount, OrderStatus status) {
        this.id = id;
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.total = total;
        this.pickupLat = pickup == null ? null : pickup.lat();
        this.pickupLng = pickup == null ? null : pickup.lng();
        this.dropoffLat = dropoff.lat();
        this.dropoffLng = dropoff.lng();
        this.itemCount = itemCount;
        this.status = status;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public OrderResponse response(Integer etaSeconds) {
        return new OrderResponse(id, status.name(), total, customerId, restaurantId, riderId,
                pickup(), dropoff(), createdAt, updatedAt, etaSeconds);
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public void setRiderId(String riderId) {
        this.riderId = riderId;
        this.updatedAt = Instant.now();
    }

    @PreUpdate
    private void updateTimestamp() {
        updatedAt = Instant.now();
    }

    public String id() { return id; }
    public String customerId() { return customerId; }
    public String restaurantId() { return restaurantId; }
    public BigDecimal total() { return total; }
    public Coordinates pickup() {
        return pickupLat == null || pickupLng == null ? null : new Coordinates(pickupLat, pickupLng);
    }
    public Coordinates dropoff() { return new Coordinates(dropoffLat, dropoffLng); }
    public int itemCount() { return itemCount; }
    public OrderStatus status() { return status; }
    public String riderId() { return riderId; }
    public Instant updatedAt() { return updatedAt; }
}
