package com.tomato.live.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "rider_locations")
public class RiderLocation {
    @Id
    @Column(name = "rider_id", length = 36)
    private String riderId;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(name = "recorded_at", nullable = false)
    private Instant timestamp;

    protected RiderLocation() {
    }

    public RiderLocation(String riderId, double lat, double lng, Instant timestamp) {
        this.riderId = riderId;
        this.lat = lat;
        this.lng = lng;
        this.timestamp = timestamp;
    }

    public String riderId() {
        return riderId;
    }

    public double lat() {
        return lat;
    }

    public double lng() {
        return lng;
    }

    public Instant timestamp() {
        return timestamp;
    }
}
