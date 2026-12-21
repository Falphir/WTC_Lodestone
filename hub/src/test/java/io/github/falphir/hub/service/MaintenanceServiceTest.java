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
import io.github.falphir.hub.entity.Maintenance;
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
        assertThat(maintenance.isOn(server("mnt-a"))).isTrue();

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

    @Test
    void theScreenNamesTheServerAndSaysWhenItsBack() {
        maintenance.start("mnt-a", null, null);
        assertThat(maintenance.screenFor(server("mnt-a")))
                .startsWith("§e§lA is under maintenance").contains("back soon").doesNotContain("§f");

        maintenance.start("mnt-a", "Moving to a new box", Instant.now().plus(Duration.ofMinutes(100)));
        assertThat(maintenance.screenFor(server("mnt-a"))).contains("§fMoving to a new box").endsWith("Back in about 2 hours.");
        assertThat(maintenance.screenFor(server("mnt-b"))).isNull();

        // in maintenance while either is on, so the later end time; none at all if one has none
        maintenance.start(null, null, Instant.now().plus(Duration.ofHours(5)));
        assertThat(maintenance.endsAt(server("mnt-a"))).isAfter(Instant.now().plus(Duration.ofHours(4)));
        maintenance.start(null, null, null);
        assertThat(maintenance.endsAt(server("mnt-a"))).isNull();
    }

    @Test
    void backInIsRoundedSoTheTextRarelyChanges() {
        assertThat(MaintenanceService.backIn(Instant.now().plusSeconds(120), false)).isEqualTo("a few minutes");
        assertThat(MaintenanceService.backIn(Instant.now().plus(Duration.ofMinutes(31)), false)).isEqualTo("about 45 minutes");
        assertThat(MaintenanceService.backIn(Instant.now().plus(Duration.ofMinutes(50)), true)).isEqualTo("~1 h");
        assertThat(MaintenanceService.backIn(Instant.now().plus(Duration.ofMinutes(170)), false)).isEqualTo("about 3 hours");
        assertThat(MaintenanceService.backIn(Instant.now().plus(Duration.ofDays(3)), true)).isEqualTo("~3 days");
    }

    @Test
    void aPlannedStartIsUpcomingUntilThenAndCanBeCancelled() {
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE servers SET capabilities = 'maintenance' WHERE id = 'mnt-a'").executeUpdate();
        entityManager.clear();
        maintenance.start("mnt-a", "Moving", Instant.now().plus(Duration.ofHours(1)), Instant.now().plus(Duration.ofMinutes(5)));

        assertThat(maintenance.isOn(server("mnt-a"))).isFalse();
        assertThat(status("mnt-a")).isEqualTo(ServerStatus.NEVER);
        MaintenanceService.ForMod mod = maintenance.forMod("mnt-a");
        assertThat(mod.screen()).isNull();
        assertThat(mod.upcoming()).contains("§fMoving");
        assertThat(mod.startsInSeconds()).isBetween(290L, 300L);
        assertThat(maintenance.forMod("mnt-b")).isEqualTo(MaintenanceService.ForMod.NONE); // no capability

        maintenance.end("mnt-a");
        assertThat(maintenance.upcomingFor(server("mnt-a"))).isNull();
        assertThat(maintenance.forMod("mnt-a").upcoming()).isNull();
    }

    @Test
    void theCountdownStartsWhenTheServerHearsOfIt() throws InterruptedException {
        Instant start = Instant.now().plus(Duration.ofMinutes(1));
        Maintenance planned = maintenance.start("mnt-a", null, start.plus(Duration.ofHours(1)), start);
        Thread.sleep(50); // the poll's delay

        maintenance.heard("mnt-a");
        Duration moved = Duration.between(start, planned.getSince());
        assertThat(moved).isGreaterThanOrEqualTo(Duration.ofMillis(50));
        assertThat(planned.getUntil()).isEqualTo(start.plus(Duration.ofHours(1)).plus(moved)); // lasts as long

        maintenance.heard("mnt-a"); // only the first hearing moves it
        assertThat(Duration.between(start, planned.getSince())).isEqualTo(moved);
    }

    @Test
    void aPlannedStartMustComeBeforeTheEnd() {
        Instant start = Instant.now().plus(Duration.ofMinutes(30));
        assertThatThrownBy(() -> maintenance.start("mnt-a", null, start.minusSeconds(60), start))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void aStartInThePastIsNow() {
        maintenance.start("mnt-a", null, null, Instant.now().minusSeconds(30));
        assertThat(maintenance.isOn(server("mnt-a"))).isTrue();
    }

    private GameServer server(String id) {
        return serverRows.findById(id).orElseThrow();
    }

    private ServerStatus status(String id) {
        return servers.status(server(id), null);
    }
}
