package io.github.falphir.hub.repository;

import io.github.falphir.hub.entity.NetworkMaintenance;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NetworkMaintenanceRepository extends JpaRepository<NetworkMaintenance, Integer> {
}
