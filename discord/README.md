# WTC Bot — Discord → Minecraft whitelist & account linking

A small Discord bot for a multi-modpack community. It turns a public application into a
**one-click approve** that whitelists players on the WTC Lodestone hub's network-wide
**whitelist**, and keeps a **Discord ↔ Minecraft account link** (one MC account per Discord
account, and vice-versa).

> This bot talks to the hub in `../hub/` over HTTP, the same way the mod does for
> `syncWhitelist`. It does not touch Minecraft servers directly (no RCON) — the hub's
> `WhitelistedPlayer` table is the single source of truth, and each server picks up
> changes on its own poll.

> The public server **status** bot is intentionally *not* part of this project — use an
> off-the-shelf status bot (MCStatus-style) as decided in the plan.

## Features

- `/apply` — opens a form; the application is posted to a **public** channel, so the community
  can see who is joining. The post carries no buttons: a message's components render for
  everyone who can see the message, and Discord has no per-user visibility for them.
- **The form explains itself.** Each field carries a line of guidance under its label (the
  Minecraft one says Java, not Bedrock, not your Discord name), the two written answers have a
  minimum length so a one-word application can't be submitted at all, and "how did you find us"
  is a dropdown rather than free text.
- **On submit** the bot validates up front (before staff see anything): the age gate
  (`minAge`, default 18) and the Minecraft name's shape. The name is only shown to staff — which
  account gets whitelisted is decided later, by the code the member links with. It also enforces **one open
  application at a time** and a **re-apply cooldown** after a denial (`applyCooldownDays`,
  default 7). Applications that pass ping the staff role(s).
- **A rejection doesn't cost them the application.** A modal can only be checked once it's
  submitted, after all five answers are written. Each rejection comes with
  a **Fix and resubmit** button that reopens the form with everything still filled in. The draft
  is held in memory for 15 minutes — the life of the button — and a click after that says to run
  `/apply` again rather than opening an empty form.
- `/review` (staff) — the Approve / Deny controls, in an **ephemeral** reply, which is the one
  place Discord makes components per-user. The option **autocompletes from the hub's pending
  applications**, each listed by Discord name, so staff pick an applicant rather than naming one
  and only reviewable applications are ever offered. Someone who has since left the server has no
  Discord name to resolve and is listed by their Discord id — still reviewable, where a member
  picker could not have found them. The card shows the applicant and a jump link to the public
  post that holds their written answers, Minecraft name included. Staff can also read the answers,
  and decide, on the dashboard's Applications page.
- **Approve** → assigns the member role and posts a welcome message telling them how to link,
  pointing to the server-info channel. It doesn't whitelist anyone: that happens when the member
  links their account with `/link`. No DMs of IPs.
- **Deny** → optional reason, DMed to the applicant; application post is stamped.
- **Decided on the dashboard** → the bot checks the hub every 30 seconds and does the same in
  Discord (role and welcome, or the DM with the reason), stamped "on the dashboard".
- **Retention** → the hub deletes decided applications nightly: approved after a day, denied once
  the re-apply cooldown is over. The public post stays in Discord until staff delete it. The privacy
  notice to pin where people run `/apply` is `PRIVACY.md` at the repo root.
- Either decision stamps the public post with the outcome and who made it, and the review card
  is replaced by the result.
- **Audit log** — if a `staffLogChannelId` is set, approvals and denials (who / when / reason) are
  logged there for a paper trail.
- `/link <code>` — approved members **connect or change** their MC account. The code comes from
  trying to join any network server: the server refuses them (not whitelisted) and shows the code
  on the kick screen, and since online mode has already had Mojang vouch for that login, claiming
  it proves they own the account. Links and whitelists it; a different account replaces the old
  one, so there's always exactly one. No username is ever typed.
- `/whois` (staff) — look up either direction of a link.
- `/unlink` (staff) — remove a link + de-whitelist.
- `/ban <mc_username> [duration] [reason]` (staff) — ban a player on every server, permanently or
  for 1/7/30 days; same list as the dashboard's Bans page. Servers kick them within seconds. Their
  link and whitelist entry are left alone, so an unban restores access as it was.
- `/unban <mc_username>` (staff) — lift a network ban. A ban someone made on one server with the
  in-game `/ban` isn't on the network list and has to be lifted on that server.
- `/resetcooldown <user>` (staff) — clear a member's re-apply cooldown so they can `/apply` again.
- `/serverinfo` — list the servers an admin has published: a card each with its IP, modpack,
  version, launcher, download link and the modpack's image as a thumbnail. Edited per server on
  the dashboard, not here; a server appears only once it's published there.
- **Auto-sync** — leaving Discord or losing the member role auto-removes the player from the
  whitelist.

### Admin commands (Administrator only)

These edit the hub's `discord_config` table at runtime via its admin API — no restart needed, and
no local state to lose.

- `/config` — opens a private, self-updating panel that configures everything: the four channels,
  the member and staff roles, the application rules (minimum age, re-apply cooldown) and branding
  (name, colour, logo). Pick a section with its buttons; channels and roles are set with Discord's own
  pickers, the rules and branding through a short form. Every change saves to the hub immediately
  and the panel's embed re-renders to show it — that's the confirmation, there's no "saved" reply.

Visibility is controlled by Discord's **Administrator** permission (adjustable per-role under
Server Settings → Integrations).

## Wording / translations

All user-facing text (command replies, embeds, modal labels, welcome/denial
messages, command descriptions) lives in **`locales/en.json`** — edit that file
to reword anything without touching code. Strings use `{placeholder}` tokens
(e.g. `{brand}`, `{name}`, `{error}`) that the bot fills in at runtime.

To add another language, copy `locales/en.json` to e.g. `locales/pt.json`,
translate the values (keep the keys and `{placeholders}` intact), and set
`BOT_LANG=pt` in `.env`. Runtime message edits take effect on the next restart;
if you change **command or option descriptions**, also re-run `npm run deploy`.

## Requirements

- **Node.js ≥ 22** (matches `package.json`'s `engines`; uses the built-in `fetch` — no extra HTTP
  client dependency).
- A running WTC Lodestone hub (`../hub/`), reachable at `HUB_URL`, with a dedicated admin account
  seeded for this bot via `lodestone.admins` in `hub/src/main/resources/application.yaml` (see
  `.env.example`).

> The bot keeps **no local state at all** — the hub is the only persistent store, and this is
> genuinely just an HTTP client: it requests, the hub replies. Channels/roles/branding/application
> rules live in `discord_config` (`src/config.js` caches them in memory, loaded on startup and kept
> live by every `/config` edit); what `/serverinfo` shows players is each server's own listing in
> `servers`, read live per invocation so a dashboard publish takes effect at once; the Discord↔MC
> account links and in-flight applications that used to be a local
> SQLite file (`links.db`) now live in `discord_links`/`discord_applications` and are read/written
> per-call through `src/db.js` → `src/hub.js`, with no caching at all. A redeployed bot process has
> nothing to lose. Run `/config` once after first boot against a fresh hub and work through its
> sections to populate it (there's no dashboard UI for this yet).

## Setup

```bash
npm install

cp .env.example .env
```

- **`.env`** — bot token, application (client) id, guild id, and the hub URL + the admin
  credentials this bot signs in with (see "Hub account" below).

### Hub account

Add a dedicated admin entry for the bot next to the existing `admin` one, following the same
pattern:
```yaml
lodestone:
  admins:
    - username: admin
      password: ${LODESTONE_ADMIN_PASSWORD:admin}
    - username: discord-bot
      password: ${LODESTONE_BOT_PASSWORD:bot}
      role: Bot
```
Then set `HUB_USERNAME=discord-bot` / `HUB_PASSWORD=<that password>` in `.env`. The bot signs in
at `/api/auth/token` exactly like a dashboard user and uses the resulting JWT as a Bearer token.

The **Bot** role has only the permissions the bot needs. Leave `role` out and the account is created as an
Owner, which can do everything. If your bot's account already existed under another name when the hub was
upgraded to roles, it's an Owner too: give it the Bot role instead on the dashboard's **Admins** page. If
commands that used to work start failing, check there that it still has that role.

### Discord Developer Portal

1. Create an application + bot; copy the **token** → `.env`.
2. Under **Bot → Privileged Gateway Intents**, enable **Server Members Intent** (required for role
   assignment and the auto-sync events).
3. Invite the bot with the `bot` + `applications.commands` scopes and permissions to
   *Manage Roles*, *Send Messages*, and *Read Message History*. Its role must sit **above** the
   member role it assigns.

### Register the slash commands (run once, and after editing a command)

```bash
npm run deploy
```

### Run

```bash
npm start
```

## Verify (matches the plan's verification section)

1. `/serverinfo` renders your servers.
2. Submit an `/apply`, then `/review` as staff -- the applicant should appear in the
   option's suggestions -- and click **Approve** → check: role assigned, welcome posted, public
   post stamped, and nothing added to the whitelist yet. Confirm a non-staff member sees no
   buttons anywhere.
3. Try to join a server with the approved account → the kick screen shows a code. `/link` it →
   the player shows up linked on the dashboard's Whitelist page and can join. Link a second
   account the same way → the first one is removed, still one row.
4. Remove the member role from a test account → confirm auto de-whitelist on the dashboard.
