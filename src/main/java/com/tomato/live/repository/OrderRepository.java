package com.tomato.live.repository;

import com.tomato.live.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, String> {
    List<Order> findAllByRiderId(String riderId);
}
