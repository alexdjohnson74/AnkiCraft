# Server setup (Bisect Hosting)

## Requirements

* Paper (or a fork such as Purpur) 1.21.x. Spigot works too but Paper is what
  this is tested against. **Vanilla, Fabric and Forge servers cannot load
  this plugin.**
* Java 21 (standard on Bisect for 1.21 servers).
* One additional TCP port. On Bisect this is the "Additional Ports" option in
  the control panel; availability depends on the plan. If you cannot get one,
  see "No extra port?" below.

## Install

1. Download `AnkiMC-<version>.jar` from the GitHub Releases page.
2. Upload it to `plugins/` via the Bisect file manager or SFTP.
3. Start the server once so `plugins/AnkiMC/config.yml` is generated.
4. Edit `config.yml`:
   * `api.port` → the additional port Bisect assigned you.
   * `api.public-url` → `http://<your server hostname or IP>:<that port>`.
     This exact string is shown to players by `/ankimc link`.
   * Adjust prices in `rewards:` to taste.
5. `/ankimc reload` (or restart).
6. Test: run `/ankimc link` in game, then from a laptop:

   ```
   curl http://<host>:<port>/api/v1/catalog
   ```

   You should get JSON back listing the rewards.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/ankimc link` | players | Issue a fresh link code (invalidates the previous Anki link). |
| `/ankimc unlink` | players | Disconnect Anki. Balance is kept. |
| `/ankimc balance` | players | Show points and queued rewards. |
| `/ankimc pending <player>` | ops | Inspect another player's balance/queue. |
| `/ankimc reload` | ops | Reload `config.yml`. |

## No extra port?

Options, in order of effort:

1. Upgrade the Bisect plan to one that includes additional ports.
2. Run a free Cloudflare Tunnel / ngrok on a machine you control that
   forwards to the server's port (only works if the port is reachable from
   that machine, which still needs the port open).
3. Open an issue describing your situation; a polling relay mode (plugin
   pulls from a tiny hosted inbox instead of listening) is a possible future
   addition.
