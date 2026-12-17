package io.github.falphir.hub.entity;

import java.util.Arrays;
import java.util.Optional;

/**
 * Everything an admin account can be allowed to do. The key is what's stored, and the authority an
 * endpoint's {@code @PreAuthorize} names. A new one also needs adding to the seeded Admin role in a
 * migration; Owner has every permission without being told.
 */
public enum Permission {

    SERVERS_VIEW("servers.view", "See servers, their stats and who's online"),
    SERVERS_EDIT("servers.edit", "Edit and publish servers, pick their MOTD, reset their tokens"),
    SERVERS_CREATE("servers.create", "Register servers and create them on PufferPanel"),
    SERVERS_POWER("servers.power", "Start, stop, restart and kill servers"),
    SERVERS_DELETE("servers.delete", "Remove servers, and their files on PufferPanel"),
    WHITELIST_MANAGE("whitelist.manage", "See and change the whitelist, Discord links and the kick message"),
    BANS_MANAGE("bans.manage", "See and change network bans and the ban message"),
    APPLICATIONS_REVIEW("applications.review", "Read applications, approve and deny them"),
    DISCORD_MANAGE("discord.manage", "Change the Discord bot's settings"),
    MOTD_MANAGE("motd.manage", "Add, edit and delete the network MOTDs"),
    AUDIT_VIEW("audit.view", "Read the history of admin changes"),
    ADMINS_MANAGE("admins.manage", "Manage the accounts and roles ranked below their own");

    private final String key;
    private final String description;

    Permission(String key, String description) {
        this.key = key;
        this.description = description;
    }

    public String key() { return key; }
    public String description() { return description; }

    /** Empty for a key no longer in this list, which a stored role or override may still hold. */
    public static Optional<Permission> of(String key) {
        return Arrays.stream(values()).filter(p -> p.key.equals(key)).findFirst();
    }
}
