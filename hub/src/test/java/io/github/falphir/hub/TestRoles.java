package io.github.falphir.hub;

import java.util.List;

/** Ids of the roles V24 seeds, for tests that need an account able to do something. */
public final class TestRoles {

    /** The first row of a fresh table, and the role can't be deleted. */
    public static final List<Long> OWNER = List.of(1L);

    private TestRoles() {}
}
