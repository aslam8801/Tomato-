package com.tomato.live.repository;

import com.tomato.live.domain.RiderLocation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RiderLocationRepository extends JpaRepository<RiderLocation, String> {
}
