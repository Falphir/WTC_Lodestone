-- Maintenance: only ops can join, the status reads MAINTENANCE and the MOTD can switch. On while
-- maintenance_since is set and maintenance_until is null or still ahead, so an end time needs no job
-- to switch it off. The message is what refused and kicked players are told; null means the default.
ALTER TABLE servers
    ADD COLUMN maintenance_since   DATETIME(6)  NULL,
    ADD COLUMN maintenance_until   DATETIME(6)  NULL,
    ADD COLUMN maintenance_message VARCHAR(500) NULL;

-- The same for every server at once. Singleton row, id always 1, like ban_settings.
CREATE TABLE network_maintenance (
    id                  INT          NOT NULL PRIMARY KEY,
    maintenance_since   DATETIME(6)  NULL,
    maintenance_until   DATETIME(6)  NULL,
    maintenance_message VARCHAR(500) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO network_maintenance (id) VALUES (1);

-- The MOTD servers show while in maintenance; at most one is flagged, the same as is_default.
ALTER TABLE motd_templates ADD COLUMN is_maintenance BOOLEAN NOT NULL DEFAULT FALSE;
