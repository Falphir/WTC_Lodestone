package io.github.falphir.hub.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class MotdServiceTest {

    private static final String WTC = "§6✦ §e§lW T C  N E T W O R K §6✦\n§2§l{modpack} §8| §7v{version}";

    @Autowired
    private MotdService motds;

    @Autowired
    private MaintenanceService maintenance;

    @Autowired
    private ServerService servers;

    @Autowired
    private io.github.falphir.hub.repository.GameServerRepository serverRows;

    @Test
    void fillsInTheListing() {
        assertThat(MotdService.render(WTC, "Greg-E", "0.6.4a", "Genesis"))
                .isEqualTo("§6✦ §e§lW T C  N E T W O R K §6✦\n§2§lGreg-E §8| §7v0.6.4a");
        assertThat(MotdService.render("Welcome to {name}", null, null, "Genesis")).isEqualTo("Welcome to Genesis");
    }

    @Test
    void aBlankValueTheTextUsesMeansNoMotdRatherThanHalfALine() {
        assertThat(MotdService.render(WTC, "Greg-E", "", "Genesis")).isNull();
        assertThat(MotdService.render(WTC, null, "0.6.4a", "Genesis")).isNull();
        // {name} isn't used, so its being blank doesn't matter
        assertThat(MotdService.render(WTC, "Greg-E", "0.6.4a", null)).isNotNull();
    }

    @Test
    void anAlignedLineIsPaddedPerServerAndItsMarkerGone() {
        String text = "§6WTC NETWORK\n{center}§2{modpack} §8| §7v{version}";

        String shortPack = MotdService.render(text, "Greg-E", "0.6.4a", null);
        String longPack = MotdService.render(text, "All the Mods 10 - ATM10", "8.4", null);

        assertThat(shortPack).startsWith("§6WTC NETWORK\n ").doesNotContain("{center}");
        assertThat(shortPack.split("\n")[1].strip()).isEqualTo("§2Greg-E §8| §7v0.6.4a");
        // the same MOTD lines up differently for a short name and a long one
        assertThat(leadingSpaces(shortPack.split("\n")[1])).isGreaterThan(leadingSpaces(longPack.split("\n")[1]));
    }

    @Test
    void spacesTypedOnAnAlignedLineAreDroppedButALeftLineIsLeftAlone() {
        assertThat(MotdService.render("{center}      W      ", null, null, null))
                .isEqualTo(MinecraftFont.pad("W", MinecraftFont.Alignment.CENTER));
        assertThat(MotdService.render("   W", null, null, null)).isEqualTo("   W");
        assertThat(MotdService.render("{right}{modpack}", "", null, null)).isNull();
    }

    @Test
    void aCentredLinesStripesStayOnlyItsInvisibleSpacesGo() {
        // the General MOTD's first line, as saved: a struck-through stripe on each side of the title
        String line = "{center}§8§m        §r§6 ✦ §e§lW T C  N E T W O R K §r§6✦ §8§m        ";

        String rendered = MotdService.render(line, null, null, null);

        assertThat(rendered).endsWith("§6✦ §8§m        "); // the second stripe, every space of it
        assertThat(rendered.stripLeading()).startsWith("§8§m        §r"); // and the first

        // plain spaces typed around a centred line still go, before and after the codes
        assertThat(MotdService.render("{center}   §6Hi   ", null, null, null).strip()).isEqualTo("§6Hi");
    }

    @Test
    void aStripeThatRunsOnFromTheLineBeforeIsVisibleOnTheNext() {
        var lines = new MinecraftFont.Lines();
        lines.trimBlankSpaces("§mstruck"); // strikethrough is still on at the end of line 1
        assertThat(lines.trimBlankSpaces("  x  ")).isEqualTo("  x  ");
        // until something turns it off
        assertThat(lines.trimBlankSpaces("§r  y  ")).isEqualTo("§ry");
    }

    private static int leadingSpaces(String line) {
        return line.length() - line.stripLeading().length();
    }

    @Test
    void aBackslashNTypedAsInServerPropertiesIsALineBreak() {
        var saved = motds.create("motd-test-newline", "first\\nsecond");
        assertThat(saved.text()).isEqualTo("first\nsecond");
    }

    @Test
    void thereIsOnlyEverOneDefault() {
        var a = motds.create("motd-test-a", "a");
        var b = motds.create("motd-test-b", "b");

        motds.makeDefault(a.id());
        motds.makeDefault(b.id());

        assertThat(motds.list()).filteredOn(MotdService.MotdView::isDefault)
                .extracting(MotdService.MotdView::name).containsExactly("motd-test-b");
    }

    @Test
    void aServerInMaintenanceShowsTheMaintenanceMotdAndGoesBackAfterwards() {
        maintenance.end(null); // a dev database's may be on, and have a maintenance MOTD
        motds.list().stream().filter(MotdService.MotdView::isMaintenance).forEach(m -> motds.setMaintenance(m.id(), false));
        var usual = motds.create("motd-test-usual", "Welcome to {name}");
        var during = motds.create("motd-test-during", "{name} is under maintenance");
        servers.register("motd-mnt", "Skyblock", new ServerService.Patch(null, null, null, null, null, null, null, null, null, null, usual.id()));

        // none marked yet: the built-in one, so the server list still says so
        maintenance.start("motd-mnt", null, null);
        assertThat(rendered()).contains("Skyblock").contains("Under maintenance").doesNotContain("back in");

        assertThat(motds.setMaintenance(during.id(), true).isMaintenance()).isTrue();
        assertThat(rendered()).isEqualTo("Skyblock is under maintenance");

        maintenance.end("motd-mnt");
        assertThat(rendered()).isEqualTo("Welcome to Skyblock");

        // unmarked, it's back to the built-in one; with an end time, that says roughly when
        maintenance.start("motd-mnt", null, java.time.Instant.now().plus(java.time.Duration.ofMinutes(40)));
        motds.setMaintenance(during.id(), false);
        assertThat(rendered()).contains("Under maintenance").contains("back in ~45 min");
    }

    @Test
    void thereIsOnlyEverOneMaintenanceMotd() {
        var a = motds.create("motd-test-ma", "a");
        var b = motds.create("motd-test-mb", "b");

        motds.setMaintenance(a.id(), true);
        motds.setMaintenance(b.id(), true);

        assertThat(motds.list()).filteredOn(MotdService.MotdView::isMaintenance)
                .extracting(MotdService.MotdView::name).containsExactly("motd-test-mb");
    }

    private String rendered() {
        return motds.renderFor(serverRows.findById("motd-mnt").orElseThrow());
    }
}
