package io.github.falphir.hub.entity;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Singleton row (id always 1): maintenance for every server at once. */
@Entity
@Table(name = "network_maintenance")
public class NetworkMaintenance {

    @Id
    private int id;

    @Embedded
    private Maintenance maintenance;

    protected NetworkMaintenance() {
        // required by JPA
    }

    public NetworkMaintenance(int id) {
        this.id = id;
    }

    /** Hibernate leaves an embedded value null when all its columns are, which is every time it's off. */
    public Maintenance getMaintenance() {
        if (maintenance == null) maintenance = new Maintenance();
        return maintenance;
    }
}
