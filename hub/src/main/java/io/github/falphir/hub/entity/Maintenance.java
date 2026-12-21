package io.github.falphir.hub.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * A server's own maintenance, or the network's. On from {@code since} until {@code until}, if set. {@code since}
 * may still be ahead: it's upcoming then, and the mod counts players down to it. Worked out on every read, so
 * neither a start nor an end time needs a job to run.
 */
@Embeddable
public class Maintenance {

    @Column(name = "maintenance_since")
    private Instant since;

    @Column(name = "maintenance_until")
    private Instant until;

    /** What refused and kicked players are told, under the server's name; null: nothing more. */
    @Column(name = "maintenance_message", length = 500)
    private String message;

    public boolean isActive() {
        Instant now = Instant.now();
        return since != null && !since.isAfter(now) && (until == null || until.isAfter(now));
    }

    /** Set to start at a time still ahead. */
    public boolean isUpcoming() {
        return since != null && since.isAfter(Instant.now());
    }

    /**
     * Starts it at {@code startsAt}, or now when that's null. Starting it again while it's on keeps when it began
     * and changes the rest; while it's upcoming, the new start time replaces the old.
     */
    public void start(String message, Instant until, Instant startsAt) {
        if (!isActive()) this.since = startsAt != null ? startsAt : Instant.now();
        this.message = message;
        this.until = until;
    }

    /** Moves a coming start, and its end with it, later by {@code by}, so it lasts as long as planned. */
    public void delay(java.time.Duration by) {
        since = since.plus(by);
        if (until != null) until = until.plus(by);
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
