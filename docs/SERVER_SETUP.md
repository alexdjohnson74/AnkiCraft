# Server setup (Bisect Hosting)

## Requirements

* Paper (or a fork such as Purpur) 1.21.x. Spigot works too but Paper is what
  this is tested against. **Vanilla, Fabric and Forge servers cannot load
  this plugin.**
* Java 25 (standard on Bisect for Minecraft 26.x servers).
* One additional TCP port. On Bisect this is the "Additional Ports" option in
  the control panel; availability depends on the plan. If you cannot get one,
  see "No extra port?" below.

## Install

1. Download `AnkiCraft-<version>.jar` from the GitHub Releases page.
2. Upload it to `plugins/` via the Bisect file manager or SFTP.
3. Start the server once so `plugins/AnkiCraft/config.yml` is generated.
4. Check `config.yml`. The shipped defaults already match this server:
   * `api.port: 9198` → the Bisect allocation named `Anki_Plugin`.
   * `api.public-url: http://165.217.128.175:9198` → shown to players by
     `/ankicraft link`.
   * Adjust prices in `rewards:` to taste. Reload with `/ankicraft reload`.
5. `/ankicraft reload` (or restart).
6. Test: run `/ankicraft link` in game, then from a laptop:

   ```
   curl http://<host>:<port>/api/v1/catalog
   ```

   You should get JSON back listing the rewards.

## Notes on specific rewards

* **Nautilus / Zombie Nautilus** are water mobs. They are held in the queue
  until the player is standing in water, then spawned beside them (checked on
  login and every 10 seconds while online). The player is told to find water.
* **Enchanted books** use `max` for the level, so they follow whatever the
  game's current max is for that enchantment.
* **Armor trims** hand over 4 templates in one purchase, one per armor piece.
* **Max-stat horse** sets vanilla maximums: speed 0.3375, jump 1.0, 30 health.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/ankicraft link` | players | Issue a fresh link code (invalidates the previous Anki link). |
| `/ankicraft unlink` | players | Disconnect Anki. Balance is kept. |
| `/ankicraft balance` | players | Show points and queued rewards. |
| `/ankicraft pending <player>` | ops | Inspect another player's balance/queue. |
| `/ankicraft reload` | ops | Reload `config.yml`. |
| `/ankicraft give <id> [player]` | ops | Hand out a reward for free (for testing). A one-of-a-kind item is reserved exactly as if it had been bought. |
| `/ankicraft unique` | ops | List who owns each one-of-a-kind (`unique: true`) item. |
| `/ankicraft release <id>` | ops | Put a one-of-a-kind item back on sale, e.g. after it was deleted in creative mode. Does not remove an existing copy. |

## Updating from an older version

Replace the jar and restart. The plugin never overwrites an existing
`plugins/AnkiCraft/config.yml`, so new rewards and settings do not appear on
their own. Either rename the old file to `config.yml.bak` and restart to get
the new defaults (do this only if you never edited it), or copy the new
entries in by hand. Never delete `data.yml`: it holds balances and links.

## No extra port?

Options, in order of effort:

1. Upgrade the Bisect plan to one that includes additional ports.
2. Run a free Cloudflare Tunnel / ngrok on a machine you control that
   forwards to the server's port (only works if the port is reachable from
   that machine, which still needs the port open).
3. Open an issue describing your situation; a polling relay mode (plugin
   pulls from a tiny hosted inbox instead of listening) is a possible future
   addition.
