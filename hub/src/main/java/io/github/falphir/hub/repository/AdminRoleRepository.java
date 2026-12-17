package io.github.falphir.hub.repository;

import java.util.List;
import java.util.Optional;

import io.github.falphir.hub.entity.AdminRole;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AdminRoleRepository extends JpaRepository<AdminRole, Long> {

    List<AdminRole> findAllByOrderByPositionAscIdAsc();

    Optional<AdminRole> findByName(String name);

    /** Seeded by the migration and never deleted, so it's always there. */
    AdminRole findByOwnerTrue();
}
