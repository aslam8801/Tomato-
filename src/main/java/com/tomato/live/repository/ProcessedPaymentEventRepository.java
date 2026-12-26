package com.tomato.live.repository;

import com.tomato.live.domain.ProcessedPaymentEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProcessedPaymentEventRepository extends JpaRepository<ProcessedPaymentEventEntity, String> {
}
