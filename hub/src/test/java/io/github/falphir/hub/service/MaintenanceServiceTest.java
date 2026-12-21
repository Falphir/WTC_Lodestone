package io.github.falphir.hub.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import io.github.falphir.hub.entity.GameServer;
import io.github.falphir.hub.repository.GameServerRepository;
import io.github.falphir.hub.service.ServerService.ServerStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/** Network maintenance is one shared row, so every test here rolls back. */
@SpringBootTest
@Transactional
class MaintenanceServiceTest {

    @Autowired private MaintenanceService maintenance;
    @Autowired private ServerService servers;
    @Autowired private GameServerRepository serverRows;
    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void noNetworkMaintenance() {
        maintenance.end(null); // a dev database's may be on
        servers.register("mnt-a", "A", null);
        servers.register("mnt-b", "B", null);
    }

    @Test
    void aServerIsInMaintenanceUntilItEnds() {
        maintenance.start("mnt-a", "Back soon", null);

        assertThat(maintenance.messageFor(server("mnt-a"))).isEqualTo("Back soon");
        assertThat(maintenance.messageFor(server("mnt-b"))).isNull();
        assertThat(status("mnt-a")).isEqualTo(ServerStatus.MAINTENANCE);
        assertThat(status("mnt-b")).isEqualTo(ServerStatus.NEVER);

        maintenance.end("mnt-a");

        assertThat(maintenance.messageFor(server("mnt-a"))).isNull();
        assertThat(status("mnt-a")).isEqualTo(ServerStatus.NEVER);
    }

    @Test
    void anEndTimeSwitchesItOffWithNothingElseRunning() {
        maintenance.start("mnt-a", null, Instant.now().plus(Duration.ofHours(1)));
        assertThat(maintenance.messageFor(server("mnt-a"))).isEqualTo(MaintenanceService.DEFAULT_MESSAGE);

        entityManager.flush();
        entityManager.createNativeQuery("UPDATE servers SET maintenance_until = :past WHERE id = 'mnt-a'")
                .setParameter("past", Instant.now().minusSeconds(1)).executeUpdate();
        entityManager.clear();

        assertThat(maintenance.messageFor(server("mnt-a"))).isNull();
        assertThat(status("mnt-a")).isEqualTo(ServerStatus.NEVER);
    }

    @Test
    void anEndTimeInThePastIsRefused() {
        assertThatThrownBy(() -> maintenance.start("mnt-a", null, Instant.now().minusSeconds(60)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(maintenance.messageFor(server("mnt-a"))).isNull();
    }

    @Test
    void theNetworkCoversEveryServerAndAServersOwnMessageWins() {
        maintenance.start(null, "Network work", null);
        maintenance.start("mnt-a", "Moving A", null);

        assertThat(maintenance.messageFor(server("mnt-a"))).isEqualTo("Moving A");
        assertThat(maintenance.messageFor(server("mnt-b"))).isEqualTo("Network work");
        assertThat(status("mnt-b")).isEqualTo(ServerStatus.MAINTENANCE);

        // ending the network leaves a server's own in place
        maintenance.end(null);
        assertThat(maintenance.messageFor(server("mnt-a"))).isEqualTo("Moving A");
        assertThat(maintenance.messageFor(server("mnt-b"))).isNull();
    }

    @Test
    void startingAgainKeepsWhenItBegan() {
        Instant since = maintenance.start("mnt-a", "First", null).getSince();
        assertThat(maintenance.start("mnt-a", "Second", null).getSince()).isEqualTo(since);
        assertThat(maintenance.messageFor(server("mnt-a"))).isEqualTo("Second");
    }

    @Test
    void disabledStillWinsOverMaintenance() {
        maintenance.start("mnt-a", null, null);
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE servers SET enabled = FALSE WHERE id = 'mnt-a'").executeUpdate();
        entityManager.clear();

        assertThat(status("mnt-a")).isEqualTo(ServerStatus.DISABLED);
    }

    private GameServer server(String id) {
        return serverRows.findById(id).orElseThrow();
    }

    private ServerStatus status(String id) {
        return servers.status(server(id), null);
    }
}
