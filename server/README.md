# Larder Lists server

A single Docker container running [PocketBase](https://pocketbase.io), with the Larder Lists schema and hooks.

## Start it

```bash
cd server
docker compose up -d --build
docker compose logs -f larder     # watch the first start; migrations run automatically
```

The `Dockerfile` pins a PocketBase version (`PB_VERSION`) and checks the download against the published checksums. PocketBase moved off GitHub in October 2026: check for newer versions at [ganigeorgiev.com/pocketbase/pocketbase/releases](https://ganigeorgiev.com/pocketbase/pocketbase/releases), then rebuild with `docker compose build --pull`. The image builds for `amd64` or `arm64` (64-bit Raspberry Pi OS) automatically.

## First-time setup

1. Create the superuser account. The first start prints a one-time setup link in the logs, or run:
   ```bash
   docker compose exec larder /pb/pocketbase superuser upsert you@example.com 'a-long-password' --dir=/pb/pb_data
   ```
2. Open the admin UI and sign in: `https://<your-domain>/_/` once the reverse proxy is set up, or before that, from another computer, through an SSH tunnel: `ssh -L 18090:127.0.0.1:18090 you@server`, then browse to `http://localhost:18090/_/`.
3. **Settings → Mail settings:** configure SMTP. Email verification and password reset need it, and invites are only claimed once a user has verified their email.
4. **Collections → users → Options:** make sure email/password auth is on. Turn on MFA later when 2FA is added to the app.

## Going on the internet

The container listens on `127.0.0.1:18090` only (change it with `LARDER_PORT` in a `.env` file). Put Apache or nginx in front of it with a Let's Encrypt certificate before anyone signs in from outside your network. Full steps for Apache (Arch and Debian layouts) and nginx are in [`docs/REVERSE_PROXY.md`](../docs/REVERSE_PROXY.md), with example configs in [`deploy/`](deploy).

## Backups

`backup.sh` makes one encrypted archive of `pb_data` (the database and uploads) and `.env` (your API key), keeps two weeks of them in `/var/backups/larder`, and can copy each one to a cloud folder with [rclone](https://rclone.org) (Nextcloud, or anything else rclone supports). Larder pauses for a second or two while its data is copied.

Set it up once:

```bash
# 1. A passphrase for the archives. Also save it in your password manager: without it the backups can't be opened.
sudo mkdir -p /root/.config/larder-backup
sudo sh -c 'umask 077; head -c 32 /dev/urandom | base64 > /root/.config/larder-backup/passphrase'
sudo cat /root/.config/larder-backup/passphrase

# 2. Optional: tell rclone about your Nextcloud (use an app password from Nextcloud's
#    Settings > Security > Devices & sessions, not your login password).
sudo rclone config create nextcloud webdav \
    url=https://cloud.example.com/remote.php/dav/files/USERNAME/ vendor=nextcloud \
    user=USERNAME pass="$(rclone obscure 'APP-PASSWORD')"

# 3. Try it.
sudo RCLONE_REMOTE=nextcloud:Backups/larder ./backup.sh

# 4. Run it every night (edit the paths in the .service file first if your clone is elsewhere).
sudo cp deploy/systemd/larder-backup.service deploy/systemd/larder-backup.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now larder-backup.timer
```

To restore: `gpg -d larder-DATE.tar.gz.gpg | tar -xz`, stop the container, put `pb_data` and `.env` back in `server/`, and start it again.

## What's in here

| Path | Purpose |
|---|---|
| `pb_migrations/` | Creates the collections and their access rules on first start |
| `pb_hooks/larder.pb.js` | Adds a household owner as member, seeds default aisle categories, and turns invites into memberships/shares |
| `pb_hooks/invites_lib.js` | Helper code shared by the hooks |
| `pb_hooks/recipe_read.pb.js` | Fill in with Claude: reads a recipe from a web page, page photos, a PDF or text |
| `pb_hooks/meal_ideas.pb.js` | Meal ideas from what's in your pantry and freezer |
| `pb_hooks/web.pb.js` | Support for the web app (fresh copies after updates; a recipe web page's photo) |
| `pb_public/` | The web app, served at `/` |

## Status

The migration and hooks were written for the PocketBase v0.23+ JavaScript API and **haven't been run yet**. Bring the container up, then check that the collections appear and the rules behave as expected (see `docs/DESIGN.md`).

## Testing the access rules

`smoke-test.sh` creates throwaway users, checks that outsiders can't see your lists, that invites turn into memberships and shares, and that sub-items stop at one level. Then it deletes everything it created. It needs `curl` and `jq`:

```bash
PB_ADMIN_EMAIL=you@example.com ./smoke-test.sh
```

## Verifying accounts without email

Invites only reach verified accounts. If your server can't send email, verify people by hand:

```bash
PB_ADMIN_EMAIL=you@example.com ./verify-user.sh                     # list unverified accounts
PB_ADMIN_EMAIL=you@example.com ./verify-user.sh name@example.com    # verify one
```

Verifying someone also applies any household or list invites waiting for them. You can do the same in the admin UI: **Collections → users →** open the user **→** switch on **verified**. Only verify addresses you know belong to the person, since verification is what stops someone signing up with another person's email to grab their invites.

## Changing a household's aisles

`set-aisles.sh` reshapes a household's aisles to match a layout file: it renames, reorders and adds aisles, and never deletes any (items stay in their aisles). `layouts/walmart.txt` follows a Walmart Supercenter's grocery sections; copy it to make your own store's layout.

```bash
PB_ADMIN_EMAIL=you@example.com ./set-aisles.sh "Our Home" layouts/walmart.txt
```

## Recipe import (optional)

With an Anthropic API key, the app can turn a recipe PDF or pasted recipe text into a combined shopping list: duplicates merged, quantities added up, items filed in your aisles. You review the list in the app before anything is added. Only verified accounts can use it.

1. Create an API key at [console.anthropic.com](https://console.anthropic.com) and set a monthly spending limit there.
2. Put it in `server/.env` (git ignores this file):
   ```bash
   echo 'ANTHROPIC_API_KEY=sk-ant-...' >> .env
   chmod 600 .env
   ```
   Optionally pick another model with `LARDER_AI_MODEL=...` (default `claude-sonnet-5-5`; a Haiku model is cheaper and fine for simple recipes).
3. Apply it: `docker compose up -d` (a restart doesn't re-read `.env`; `up -d` recreates the container with the new settings).
4. Try it without the app: `LARDER_EMAIL=you@example.com ./test-import.sh recipes.pdf`

The same key also turns on **Meal ideas** (dinner, lunch or breakfast ideas within a chosen time, made mostly from what's in your pantry and freezer lists) and **Fill in with Claude** for recipes (in the app and on the web): Claude reads a recipe from a web page, photos of book pages, a PDF or pasted text into the recipe form. For a web page, the server fetches the page itself (public addresses only).

Leave `ANTHROPIC_API_KEY` unset and the app hides the import option and Fill in with Claude.

## Store fliers (optional, unofficial)

The server can fetch this week's fliers from Flipp. The app then tags items on your lists that are
on sale ("🏷 $3.97 at Walmart · until Thu"), and has a deals page (the 🏷️ button on the home screen)
where you can search deals, open a store's real flier, and tap products to add them to a list.

Flipp has no public API. This uses the same addresses Flipp's own website reads from, which Flipp
hasn't agreed to and can change or block at any time. It's off unless you turn it on, it fetches
only every six hours, and the number of postal codes it fetches is capped.

Each household can choose its own postal code and stores, in the app (the household's page, as its
owner). Households that don't, and personal lists, use the server's default. Add to `server/.env`:

```
LARDER_FLYERS=on
# The default area and stores. Stores are "grocery" (grocery fliers; also what blank means), "all"
# (every flier, pet stores and hardware included), or store names separated by commas (part of a
# name is enough). Sale tags on list items only ever use grocery fliers.
LARDER_FLYERS_POSTAL_CODE=T9W1B8
LARDER_FLYERS_STORES=all
# Optional: how many different postal codes to fetch at most (default 5). The default comes first,
# then households in the order they were created.
LARDER_FLYERS_MAX_AREAS=5
```

Then recreate the container and fetch once by hand to see what came in:

```bash
sudo docker compose up -d --force-recreate
PB_ADMIN_EMAIL=you@example.com ./flyers.sh          # each postal code, its stores, and other stores there
PB_ADMIN_EMAIL=you@example.com ./flyers.sh bacon    # ...plus the deals matching "bacon"
```

After that it refreshes every six hours, and fetches a postal code a household has just set within
15 minutes. To turn fliers off, set `LARDER_FLYERS=off` and recreate the container; phones drop their
deals the next time they open.

## The web app

Open the server's address in a browser (for example `https://larder.example.com`) to use Larder Lists on a computer: sign in with your app email and password to see your lists and recipes, tick things off, add items, and add, edit, print or email recipes, with Fill in with Claude for pasting a recipe from a web page. Changes show up straight away on phones, and the other way round. It's plain HTML and JavaScript in `pb_public/`, with nothing to build: after `git pull`, restart the container.

## Web pages: sign-in page, privacy policy, account deletion

The server shows these pages (used by the app and needed for app stores):

- `/` — the web app's sign-in page: what this server is, and links to the others
- `/privacy` — the privacy policy (built from `docs/PRIVACY.md`; after changing that file, run
  `python3 tools/make_privacy_page.py`)
- `/delete-account` — lets someone delete their account without the app

They show a contact for whoever runs the server. Set it in `server/.env`, then recreate the container:

```
LARDER_CONTACT=you@example.com
```

Deleting an account removes it with its personal lists and remembered products. A household the
person owns passes to its longest-standing other member (or is deleted if nobody else is in it), and
what they made in shared households stays with that household. Backups made before the deletion
still contain the account until they expire (14 days with `backup.sh`).

