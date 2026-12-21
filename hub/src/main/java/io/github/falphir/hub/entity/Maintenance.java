package io.github.falphir.hub.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * A server's own maintenance, or the network's. On while {@code since} is set and {@code until} is null or
 * still ahead: worked out on every read, so an end time switches it off with no job to run.
 */
@Embeddable
public class Maintenance {

    @Column(name = "maintenance_since")
    private Instant since;

    @Column(name = "maintenance_until")
    private Instant until;

    /** What refused and kicked players are told; null means the default. */
    @Column(name = "maintenance_message", length = 500)
    private String message;

    public boolean isActive() {
        return since != null && (until == null || until.isAfter(Instant.now()));
    }

    /** Starting it again while it's on keeps when it began and changes the rest. */
    public void start(String message, Instant until) {
        if (!isActive()) this.since = Instant.now();
        this.message = message;
        this.until = until;
    }

    public void end() {
        since = null;
        until = null;
        message = null;
    }

    public Instant getSince() { return since; }
    public Instant getUntil() { return until; }
    public String getMessage() { return message; }
}
