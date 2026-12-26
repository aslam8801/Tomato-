package com.tomato.live.domain;

import com.tomato.live.domain.ApiModels.Coordinates;
import com.tomato.live.domain.ApiModels.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "actors")
public class ActorEntity {
    @Id
    @Column(length = 36)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "location_lat")
    private Double locationLat;

    @Column(name = "location_lng")
    private Double locationLng;

    protected ActorEntity() {
    }

    public ActorEntity(String id, Role role, int capacity, Coordinates location) {
        this.id = id;
        this.role = role;
        this.capacity = capacity;
        setLocation(location);
    }

    public String id() {
        return id;
    }

    public Role role() {
        return role;
    }

    public int capacity() {
        return capacity;
    }

    public Coordinates location() {
        return locationLat == null || locationLng == null
                ? null
                : new Coordinates(locationLat, locationLng);
    }

    public void setLocation(Coordinates location) {
        locationLat = location == null ? null : location.lat();
        locationLng = location == null ? null : location.lng();
    }
}
