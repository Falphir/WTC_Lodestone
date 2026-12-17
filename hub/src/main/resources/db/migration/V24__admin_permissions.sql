-- What each admin account may do: ranked roles holding permissions, plus per-account exceptions.
-- Permission keys are io.github.falphir.hub.entity.Permission.
CREATE TABLE admin_roles (
    id        BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    name      VARCHAR(64)  NOT NULL,
    -- rank, lowest number highest: an account manages only accounts and roles ranked below it
    position  INT          NOT NULL,
    -- the one role that has every permission, so it needs no rows in admin_role_permissions
    owner     BOOLEAN      NOT NULL DEFAULT FALSE,
    UNIQUE KEY uk_admin_roles_name (name)
);

CREATE TABLE admin_role_permissions (
    role_id     BIGINT       NOT NULL,
    permission  VARCHAR(64)  NOT NULL,
    PRIMARY KEY (role_id, permission),
    CONSTRAINT fk_admin_role_permissions_role FOREIGN KEY (role_id) REFERENCES admin_roles (id) ON DELETE CASCADE
);

-- No cascade from the role: one that's still assigned can't be deleted.
CREATE TABLE admin_user_roles (
    admin_user_id  BIGINT  NOT NULL,
    role_id        BIGINT  NOT NULL,
    PRIMARY KEY (admin_user_id, role_id),
    CONSTRAINT fk_admin_user_roles_user FOREIGN KEY (admin_user_id) REFERENCES admin_users (id) ON DELETE CASCADE,
    CONSTRAINT fk_admin_user_roles_role FOREIGN KEY (role_id) REFERENCES admin_roles (id)
);

CREATE TABLE admin_user_permission_overrides (
    admin_user_id  BIGINT       NOT NULL,
    permission     VARCHAR(64)  NOT NULL,
    -- true adds it to what the roles give, false takes it away
    granted        BOOLEAN      NOT NULL,
    PRIMARY KEY (admin_user_id, permission),
    CONSTRAINT fk_admin_user_overrides_user FOREIGN KEY (admin_user_id) REFERENCES admin_users (id) ON DELETE CASCADE
);

INSERT INTO admin_roles (name, position, owner) VALUES
    ('Owner', 0, TRUE),
    ('Admin', 1, FALSE),
    ('Moderator', 2, FALSE),
    ('Bot', 3, FALSE);

INSERT INTO admin_role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM admin_roles r
JOIN (
    SELECT 'Admin' AS role, 'servers.view' AS permission
    UNION ALL SELECT 'Admin', 'servers.edit'
    UNION ALL SELECT 'Admin', 'servers.create'
    UNION ALL SELECT 'Admin', 'servers.power'
    UNION ALL SELECT 'Admin', 'servers.delete'
    UNION ALL SELECT 'Admin', 'whitelist.manage'
    UNION ALL SELECT 'Admin', 'bans.manage'
    UNION ALL SELECT 'Admin', 'applications.review'
    UNION ALL SELECT 'Admin', 'discord.manage'
    UNION ALL SELECT 'Admin', 'motd.manage'
    UNION ALL SELECT 'Admin', 'audit.view'
    UNION ALL SELECT 'Admin', 'admins.manage'
    UNION ALL SELECT 'Moderator', 'servers.view'
    UNION ALL SELECT 'Moderator', 'whitelist.manage'
    UNION ALL SELECT 'Moderator', 'bans.manage'
    UNION ALL SELECT 'Moderator', 'applications.review'
    UNION ALL SELECT 'Bot', 'servers.view'
    UNION ALL SELECT 'Bot', 'whitelist.manage'
    UNION ALL SELECT 'Bot', 'bans.manage'
    UNION ALL SELECT 'Bot', 'applications.review'
    UNION ALL SELECT 'Bot', 'discord.manage'
) p ON p.role = r.name;

-- Accounts from before this could do everything, so they still can. The bot's seeded account is the
-- exception: its role covers every call it makes.
INSERT INTO admin_user_roles (admin_user_id, role_id)
SELECT u.id, r.id
FROM admin_users u
JOIN admin_roles r ON r.name = IF(u.username = 'discord-bot', 'Bot', 'Owner');
