package io.github.falphir.hub.entity;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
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
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;

@Entity
@Table(name = "admin_users")
public class AdminUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    // Eager, like the overrides: permissions are read on every request, outside any transaction.
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "admin_user_roles", joinColumns = @JoinColumn(name = "admin_user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<AdminRole> roles = new HashSet<>();

    /** Permission key to true (added to what the roles give) or false (taken away). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "admin_user_permission_overrides", joinColumns = @JoinColumn(name = "admin_user_id"))
    @MapKeyColumn(name = "permission", length = 64)
    @Column(name = "granted", nullable = false)
    private Map<String, Boolean> overrides = new HashMap<>();

    protected AdminUser() {
        // required by JPA
    }

    public AdminUser(String username, String passwordHash) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.createdAt = Instant.now();
    }

    public void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setRoles(Collection<AdminRole> roles) {
        this.roles.clear();
        this.roles.addAll(roles);
    }

    public void setOverrides(Map<Permission, Boolean> overrides) {
        this.overrides.clear();
        overrides.forEach((permission, granted) -> this.overrides.put(permission.key(), granted));
    }

    public boolean isOwner() {
        return roles.stream().anyMatch(AdminRole::isOwner);
    }

    /** The position of its highest role, so lower is higher; last of all without one. */
    public int rank() {
        return roles.stream().mapToInt(AdminRole::getPosition).min().orElse(Integer.MAX_VALUE);
    }

    public Set<Permission> effectivePermissions() {
        return effectivePermissions(roles, getOverrides());
    }

    /** The roles' permissions, plus what's granted, minus what's revoked. An Owner has them all regardless. */
    public static Set<Permission> effectivePermissions(Collection<AdminRole> roles, Map<Permission, Boolean> overrides) {
        if (roles.stream().anyMatch(AdminRole::isOwner)) return EnumSet.allOf(Permission.class);
        Set<Permission> effective = EnumSet.noneOf(Permission.class);
        roles.forEach(role -> effective.addAll(role.getPermissions()));
        overrides.forEach((permission, granted) -> {
            if (granted) effective.add(permission);
            else effective.remove(permission);
        });
        return effective;
    }

    public Set<AdminRole> getRoles() { return Set.copyOf(roles); }

    public Map<Permission, Boolean> getOverrides() {
        Map<Permission, Boolean> known = new EnumMap<>(Permission.class);
        overrides.forEach((key, granted) -> Permission.of(key).ifPresent(p -> known.put(p, granted)));
        return known;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public boolean isEnabled() { return enabled; }
    public Instant getCreatedAt() { return createdAt; }
}
