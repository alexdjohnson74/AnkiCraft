# AnkiCraft

Study flashcards in [Anki](https://apps.ankiweb.net), get rewarded in Minecraft.

Every **Good** or **Easy** answer you give in Anki earns points on a specific
Minecraft server. Spend those points in the add-on on ores, enchanted weapons
and tools, enchanted books, rare items, or pets that spawn next to you already
tamed and bonded to you (including max-stat horses). Rewards are
delivered the next time you log in, or immediately if you are already online.

On a server that also runs the AvatarBending plugin, the Shop has a **Bending**
tab: pick what you bend (air, earth, fire or water), buy ability scrolls at
each level they come in, or spend 1,000 points to become the server's one
Avatar, who can use every element's scrolls.

The whole catalog and every price is defined by the server owner in one
config file; see `server_plugin/src/main/resources/config.yml` for the
defaults.

Inspired by [Ankimon](https://github.com/Unlucky-Life/ankimon).

The project has two halves:

| Part | Who installs it | Folder |
| --- | --- | --- |
| **Anki add-on** (Python) | every player, in their own Anki | `anki_addon/` |
| **Paper server plugin** (Java) | the server owner, once | `server_plugin/` |

Points only count on the one server whose plugin issued your link code. The
add-on cannot talk to any other server.

## For players

Print-friendly one-page version: [docs/AnkiCraft-Player-Guide.pdf](docs/AnkiCraft-Player-Guide.pdf)

1. Join the server and run `/ankicraft link`. It gives you a one-time **link code**.
2. Download the latest `ankicraft.ankiaddon` from the
   [Releases](../../releases) page and double-click it (or Anki →
   Tools → Add-ons → Install from file).
3. Restart Anki. A new **AnkiCraft** menu appears in the menu bar. Choose
   **Link Minecraft account**, enter your **Minecraft username** and the
   **link code**, then click **Link**.
4. Review cards. Open **AnkiCraft → Shop** any time to see your balance,
   browse items by category, and buy with your points.
5. If the Shop has a **Bending** tab, choose your class there first: it decides
   which scrolls you can cast on the server. Your first choice is free.

Updates: when a new version is released, the add-on offers it the next time
Anki starts. Click **Yes**, then restart Anki. (Versions before 0.2.1 cannot do
this; install 0.2.1 or later from the Releases page once.)

Your Anki account is now tied to your Minecraft username on that server.
If you ever need to re-link (new computer, lost code), run `/ankicraft link` again
in game. This invalidates the old code.

## For the server owner

See [docs/SERVER_SETUP.md](docs/SERVER_SETUP.md). Short version: drop
`AnkiCraft-x.y.z.jar` into `plugins/`, open one extra TCP port on your host, and
set `api.port` and `api.public-url` in `plugins/AnkiCraft/config.yml`.

## How it works

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Development

* Add-on: `scripts/install_addon_dev.sh` symlinks `anki_addon/ankicraft` into
  your local Anki add-ons folder for live development.
* Plugin: `cd server_plugin && gradle build` (needs JDK 25; Gradle downloads one if missing). The jar lands in
  `server_plugin/build/libs/`.
* Trying it out: `scripts/test_server.sh` runs a private Paper server on this
  computer with the plugin (and AvatarBending, if its checkout is found next to
  this one). `scripts/preview_shop.sh` then opens the Shop window from this
  checkout on its own, against that server and with a test account, without
  touching the add-on installed in Anki or its link to the real server.
* Release: push a tag like `v0.1.0`. GitHub Actions builds the plugin jar and
  packages the add-on, then attaches both to a GitHub Release. Players'
  add-ons pick the new release up by themselves on their next Anki start.

## License

MIT
