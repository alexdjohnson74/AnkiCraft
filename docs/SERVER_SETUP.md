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

## The Bending tab (optional)

The Shop gets a **Bending** tab when the AvatarBending plugin runs on the same
server. Put `AvatarBending-<version>.jar` (0.3.0 or later) in `plugins/` next
to AnkiCraft and restart. Without it there is no tab and nothing else changes.

What players do there:

* **Read a short introduction**, the first time they open the tab (the add-on
  remembers this per account; a player who already has an element skips it).
* **Choose an element**: air, earth, fire or water. That is what they bend on
  the server. It takes effect at once if they are online, otherwise the next
  time they join. "Change element" at the bottom of their shop brings the
  choice back; changing is free unless `class-change-cost` says otherwise.
* **Buy scrolls** for their element, each ability at every level it comes in,
  next to their element's items and the things every bender can use (the
  scroll satchel and so on). From then on the tab opens straight on this.
* **Become the Avatar**, at the bottom of that shop, who can cast every
  element's scrolls and sees one tab per element. There is only one. The title
  is free again when its holder picks a single element in the shop (no points
  are returned), or when an admin runs `/bending avatar clear`. A player must
  have joined the server before they can claim it.

Prices and limits are in the `bending:` section of `config.yml`:

| Setting | Default | |
| --- | --- | --- |
| `avatar-cost` | 1000 | Points to become the Avatar. |
| `class-change-cost` | 0 | Points to change element after the first, free choice. |
| `scrolls.novice` / `adept` / `master` | 100 / 250 / 500 | One scroll of that level. |
| `scroll-max` | 16 | Most scrolls of one kind in one purchase. No limit on how many a player owns. |
| `overrides` | none | Per ability: a multiplier, exact prices, or `false` to not sell it. |
| `items.satchel` | 100 | Holds nine scrolls. Any bender. 0 = not sold (the same for every item). |
| `items.glider` / `items.sky_sailer` | 1500 / 2000 | Airbenders and the Avatar only. |
| `items.tenzin_robes_chest` / `items.zaheer_robes_chest` | 1500 | Airbenders and the Avatar only. The chest piece carries the robe's power. Needs an AvatarBending build that has the robes. |
| `items.<robes>_legs` / `items.<robes>_boots` | 400 | The rest of Tenzin's, Zaheer's and the Dragon of the West's sets: cloth armour only. |
| `items.metalbending_gauntlets` | 1500 | Earthbenders and the Avatar only. A master metalbender fires a grappling cable from them with the swap-hands key. |
| `items.iroh_robes_chest` / `_legs` / `_boots` | 1500 / 400 / 400 | Firebenders and the Avatar only. The Dragon of the West robe set: the chest piece makes fire shots curve slightly toward the target, mends its wearer in fire, sets alight whoever strikes them by hand, and stops freezing. Needs an AvatarBending build that has it. |
| `items.kyoshi_robes_chest` / `_legs` / `_boots` and `items.katara_robes_chest` / `_legs` / `_boots` | 500 / 500 / 500 | Kyoshi's set is for earthbenders and the Avatar, Katara's for waterbenders and the Avatar. Kyoshi's chest piece stops fall damage and takes away 60% of knockback; Katara's mends in water or rain, stops freezing and makes swimming and digging underwater easy. Each piece worn, the skirt and boots included, also gives a level of Resistance (all three: Resistance III). Needs an AvatarBending build that has them. |
| `items.sonam_glider` / `items.sonam_staff` | 3000 / 2500 | One of each on the server, and for the Avatar alone: nobody else can buy, pick up or keep one. |
| `avatar-only` | `[sonam_staff, sonam_glider]` | More item ids to sell to the Avatar alone. AvatarBending reserves those two by itself. |
| `items.meteor_sword` / `items.throwing_knife` | 2000 / 1000 | One of each on the server. Any bender. |
| `enabled` | true | `false` hides the tab. |

`/ankicraft check` says whether the tab is on and builds everything it sells
once, without giving it to anyone.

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
| `/ankicraft check [id]` | ops | Build every item in the shop once, without giving it to anyone, and report any this server version rejects. With an id, show that item. |
| `/ankicraft points <player> <amount>` | ops | Add points to a player, or take them away with a negative amount. |
| `/ankicraft give <id> [player]` | ops | Hand out a reward for free (for testing). A one-of-a-kind item is reserved exactly as if it had been bought. |
| `/ankicraft unique` | ops | List who owns each one-of-a-kind (`unique: true`) item. |
| `/ankicraft release <id>` | ops | Put a one-of-a-kind item back on sale, e.g. after it was deleted in creative mode. Does not remove an existing copy. |

## Updating from an older version

Replace the jar and restart. The plugin never overwrites an existing
`plugins/AnkiCraft/config.yml`, so new rewards and settings do not appear on
their own. Either rename the old file to `config.yml.bak` and restart to get
the new defaults (do this only if you never edited it), or copy the new
entries in by hand. Never delete `data.yml`: it holds balances and links.

### To 0.3.0

* **Legendary Gear is gone** (the six one-of-a-kind god items and their
  powers). Delete those six entries and the `abilities:` section from your
  `config.yml`; left in, they are sold as plain enchanted items with no powers.
  Copies already in the world stay, also without powers.
* **Shorter category names.** They come from each reward's `category:` in
  `config.yml`, so rename them there: Building Blocks → Blocks, Hard-to-Find
  Materials → Materials, Enchanted Books → Books, Armor Trims → Trims,
  Legendary Mounts → Mounts, and Other Pets → Parrots (the parrots) and Mounts
  (the rest).
* **Bending tab.** Copy the `bending:` section from the new default
  `config.yml`, and install AvatarBending 0.3.0 or later (see above).
* Players need add-on 0.3.0 for the Bending tab. Older add-ons keep working
  and simply do not show it.

## No extra port?

Options, in order of effort:

1. Upgrade the Bisect plan to one that includes additional ports.
2. Run a free Cloudflare Tunnel / ngrok on a machine you control that
   forwards to the server's port (only works if the port is reachable from
   that machine, which still needs the port open).
3. Open an issue describing your situation; a polling relay mode (plugin
   pulls from a tiny hosted inbox instead of listening) is a possible future
   addition.
