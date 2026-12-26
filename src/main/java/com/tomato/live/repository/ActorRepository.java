package com.tomato.live.repository;

import com.tomato.live.domain.ActorEntity;
import com.tomato.live.domain.ApiModels.Role;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ActorRepository extends JpaRepository<ActorEntity, String> {
    List<ActorEntity> findAllByRole(Role role);
}
