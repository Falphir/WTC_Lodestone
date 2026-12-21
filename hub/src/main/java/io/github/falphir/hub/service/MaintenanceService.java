package io.github.falphir.hub.service;

import java.time.Instant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import io.github.falphir.hub.entity.GameServer;
import io.github.falphir.hub.entity.Maintenance;
import io.github.falphir.hub.entity.NetworkMaintenance;
import io.github.falphir.hub.repository.GameServerRepository;
import io.github.falphir.hub.repository.NetworkMaintenanceRepository;

/**
 * Maintenance for one server or the whole network: only ops can join (the mod checks), the status reads
 * MAINTENANCE, and the MOTD can switch. A server is in it when its own or the network's is on.
 * <p>
 * ponytail: an end time passing writes no audit row and fires no HubEvent, since nothing runs then;
 * dashboards catch up on their own refresh. Add a scheduled sweep if that ever matters.
 */
@Service
public class MaintenanceService {

    public static final String DEFAULT_MESSAGE = "This server is under maintenance. Please come back later.";

    /** What a mod build that can refuse logins for maintenance reports. */
    public static final String CAPABILITY = "maintenance";

    private static final int NETWORK = 1;

    private final GameServerRepository servers;
    private final NetworkMaintenanceRepository network;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;

    public MaintenanceService(GameServerRepository servers, NetworkMaintenanceRepository network,
            ApplicationEventPublisher events, AuditLog audit) {
        this.servers = servers;
        this.network = network;
        this.events = events;
        this.audit = audit;
    }

    /** Puts a server, or with {@code serverId} null the whole network, into maintenance; again while on, changes it. */
    @Transactional
    public Maintenance start(String serverId, String message, Instant until) {
        if (until != null && !until.isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end time has to be in the future");
        }
        Maintenance maintenance = of(serverId);
        maintenance.start(message == null || message.isBlank() ? null : message.strip(), until);
        audit.record(action(serverId), target(serverId), until == null ? "on" : "on until " + until);
        events.publishEvent(HubEvent.servers(serverId));
        return maintenance;
    }

    /** Takes a server, or the network, out of maintenance. Nothing happens, and nothing is recorded, when it wasn't in it. */
    @Transactional
    public void end(String serverId) {
        Maintenance maintenance = of(serverId);
        if (!maintenance.isActive()) return;
        maintenance.end();
        audit.record(action(serverId), target(serverId), "off");
        events.publishEvent(HubEvent.servers(serverId));
    }

    /** The network-wide maintenance, on or not. */
    @Transactional(readOnly = true)
    public Maintenance network() {
        return network.findById(NETWORK).map(NetworkMaintenance::getMaintenance).orElseGet(Maintenance::new);
    }

    public boolean isOn(GameServer server) {
        return server.getMaintenance().isActive() || network().isActive();
    }

    /** What players are told while this server is in maintenance: its own message, else the network's, else the default. Null when it isn't. */
    public String messageFor(GameServer server) {
        Maintenance own = server.getMaintenance();
        Maintenance all = network();
        if (!own.isActive() && !all.isActive()) return null;
        if (own.isActive() && own.getMessage() != null) return own.getMessage();
        if (all.isActive() && all.getMessage() != null) return all.getMessage();
        return DEFAULT_MESSAGE;
    }

    /** As {@link #messageFor}, for the bridge: also null for a mod build that can't refuse logins, which leaves it unchanged. */
    @Transactional(readOnly = true)
    public String forMod(String serverId) {
        return servers.findById(serverId).filter(s -> s.supports(CAPABILITY)).map(this::messageFor).orElse(null);
    }

    private Maintenance of(String serverId) {
        if (serverId == null) {
            return network.findById(NETWORK).orElseGet(() -> network.save(new NetworkMaintenance(NETWORK))).getMaintenance();
        }
        return servers.findById(serverId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown server '" + serverId + "'"))
                .getMaintenance();
    }

    private static String action(String serverId) {
        return serverId == null ? "network.maintenance" : "server.maintenance";
    }

    private static String target(String serverId) {
        return serverId == null ? "network" : serverId;
    }
}
