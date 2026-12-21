package io.github.falphir.lodestone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class MaintenanceTimesTest {

    @Test
    void whenTakesSecondsMinutesOrHours() {
        assertEquals(0L, MaintenanceTimes.parse("now"));
        assertEquals(30L, MaintenanceTimes.parse("30s"));
        assertEquals(300L, MaintenanceTimes.parse("5m"));
        assertEquals(300L, MaintenanceTimes.parse("5")); // a bare number is minutes
        assertEquals(7200L, MaintenanceTimes.parse("2H"));
        assertEquals(48 * 3600L, MaintenanceTimes.parse("48h"));
    }

    @Test
    void whenRefusesAnythingElse() {
        assertNull(MaintenanceTimes.parse("49h"));
        assertNull(MaintenanceTimes.parse("5d"));
        assertNull(MaintenanceTimes.parse("soon"));
        assertNull(MaintenanceTimes.parse("-5m"));
    }
}
