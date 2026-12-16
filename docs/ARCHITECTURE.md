# Architecture

```
 Player's computer                        Bisect-hosted Minecraft server
 ┌───────────────────────┐   HTTPS/HTTP   ┌──────────────────────────────┐
 │ Anki                  │  JSON, port    │ Paper                         │
 │  └ AnkiCraft add-on      │  25580 ─────▶  │  └ AnkiCraft plugin              │
 │     • counts Good/Easy│                │     • HTTP API (JDK built-in) │
 │     • batches, retries│  ◀─────        │     • balances + reward queue │
 │     • link / claim UI │  balance,      │     • delivers on PlayerJoin  │
 └───────────────────────┘  catalog       └──────────────────────────────┘
```

## Trust model

* **The server is the source of truth.** Point values, the reward catalog,
  prices, daily caps and balances all live in the plugin. The add-on only
  reports *counts* of Good/Easy answers and asks to spend points. Editing the
  add-on cannot change what a review is worth.
* **One server only.** A player's add-on holds a token issued by exactly one
  plugin instance via `/ankicraft link`. There is no global registry; the token is
  meaningless anywhere else.
* **Per-player tokens, no shared secret.** Each player gets their own 40-char
  token when they redeem their one-time 8-char link code. Re-linking rotates
  the token. Nobody ever needs the RCON password or server console.
* **Abuse limits.** `points.max-batch-size` trims absurd batches. The daily
  cap is off by default (`points.daily-cap: 0`), so nothing bounds what a
  modified client could earn per day; set it above 0 to bring that limit back.
  A truly honest-client guarantee would need Anki's review log to be verified
  server-side, which is out of scope.
* **Idempotent reporting.** Each batch carries a UUID. If the network drops
  after the server credited it but before the add-on heard back, the retry is
  recognised and not double-counted.

## Add-on flow

1. `reviewer_did_answer_card` fires with ease 1–4. Only 3 (Good) and 4 (Easy)
   are counted, into `user_files/state.json`.
2. A `QTimer` (default 120 s) and profile-close both call `tracker.flush()`,
   which POSTs `/api/v1/reviews` in a background thread. On failure the counts
   stay local and the same batch id is reused next time.
3. The Shop window (AnkiCraft menu) calls `/status` and `/catalog`, then `/claim`.

## Plugin flow

1. `/ankicraft link` → `DataStore.newLinkCode` → player pastes code into Anki →
   `POST /link` → `redeemLinkCode` → token.
2. `POST /reviews` → `markBatch` (dedupe) → `credit` (daily cap applied, if one is set).
3. `POST /claim` → `debit` → `addPending`. If the player is online, delivery
   runs immediately on the main thread; otherwise `JoinListener` delivers
   `join-delay-ticks` after their next login. A 10-second repeating task
   retries anything held back (e.g. a nautilus waiting for water).
4. Items (ores, enchanted gear, books) go to the inventory via `addItem`;
   overflow is dropped at the feet. Pets are spawned 1.5 blocks away,
   `setTamed(true)` + `setOwner(player)`, with optional variant, saddle,
   attributes (max-stat horses) and a custom name.

All state is in `plugins/AnkiCraft/data.yml`, saved every minute if dirty and
on shutdown.

## Why HTTP and not RCON

RCON would mean every player holding the server's console password. The
plugin's own API lets each player hold only a token for their own account.
The cost is one extra open TCP port on the host.

## Not yet done / ideas

* TLS. Right now the API is plain HTTP; the token is the only secret and it
  only grants access to that player's own rewards. A reverse proxy or
  Cloudflare Tunnel in front of the port would add HTTPS.
* Streak bonuses, deck filters (only count certain decks), daily goals.
* A chat broadcast when someone claims a rare reward.
* Mod-loader (Fabric/Forge) version of the plugin if the server isn't Paper.
