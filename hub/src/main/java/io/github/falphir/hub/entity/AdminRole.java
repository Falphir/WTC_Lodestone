package io.github.falphir.hub.entity;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

/** A named bundle of permissions with a rank: the lower the position, the higher the role. */
@Entity
@Table(name = "admin_roles")
public class AdminRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String name;

    @Column(nullable = false)
    private int position;

    /** The one role with every permission, at the top. Seeded by the migration, never created here. */
    @Column(nullable = false, updatable = false)
    private boolean owner;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "admin_role_permissions", joinColumns = @JoinColumn(name = "role_id"))
    @Column(name = "permission", nullable = false, length = 64)
    private Set<String> permissions = new HashSet<>();

    protected AdminRole() {
        // required by JPA
    }

    public AdminRole(String name, int position, Set<Permission> permissions) {
        this.name = name;
        this.position = position;
        permissions.forEach(p -> this.permissions.add(p.key()));
    }

    public void change(String name, Set<Permission> permissions) {
        this.name = name;
        this.permissions.clear();
        permissions.forEach(p -> this.permissions.add(p.key()));
    }

    public void setPosition(int position) {
        this.position = position;
    }

    public Set<Permission> getPermissions() {
        if (owner) return EnumSet.allOf(Permission.class);
        Set<Permission> known = EnumSet.noneOf(Permission.class);
        permissions.forEach(key -> Permission.of(key).ifPresent(known::add));
        return known;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public int getPosition() { return position; }
    public boolean isOwner() { return owner; }
}
