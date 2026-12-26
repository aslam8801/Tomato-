package com.tomato.live.repository;

import com.tomato.live.domain.DispatchOfferEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DispatchOfferRepository extends JpaRepository<DispatchOfferEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select offer from DispatchOfferEntity offer where offer.id = :id")
    Optional<DispatchOfferEntity> findByIdForUpdate(@Param("id") String id);

    List<DispatchOfferEntity> findAllByRiderIdAndActiveTrue(String riderId);

    List<DispatchOfferEntity> findAllByActiveTrue();

    Optional<DispatchOfferEntity> findFirstByOrderIdAndActiveTrue(String orderId);
}
