# AnkiCraft configuration

Most settings are edited through the **AnkiCraft** menu; you rarely need this page.

* `server_url` – base URL of the AnkiCraft API on your Minecraft server, for
  example `http://play.example.com:25580`. The server owner gives you this.
  It is normally filled in automatically when you link.
* `mc_username` – your Minecraft username on that server.
* `link_token` – the secret issued when you ran `/ankicraft link` in game.
* `send_interval_seconds` – how often batched review counts are sent to the
  server. Counts are never lost: if the server is unreachable they are kept
  locally and sent later.
* `show_tray_messages` – show a small popup when rewards are queued.
