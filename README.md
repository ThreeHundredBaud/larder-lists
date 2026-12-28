# Larder Lists

**Shared lists for groceries and gifts.**

[![Android build](https://github.com/ThreeHundredBaud/larder-lists/actions/workflows/android.yml/badge.svg)](https://github.com/ThreeHundredBaud/larder-lists/actions/workflows/android.yml)

Larder Lists is a free, open-source Android app for shared shopping lists: groceries, gift lists, and anything else you need to tick off together. It runs against your own self-hosted server (a single Docker container), so your lists stay on your hardware.

> Status: early design / scaffolding. Not usable yet.

## Features (planned for v1)

- **One line per item**, with an optional sub-list (one level deep). Example: *Cat food* → Salmon pâté, Turkey feast, Ocean whitefish.
- **Expand and collapse** sub-lists with a chevron; an always-open "Add to…" field lets you type several sub-items in a row.
- **Checkboxes mean "bought."** Only the checkbox completes an item — no surprise long-press actions. Checked items stay in place.
- **Aisle categories.** Items are grouped by category (Produce, Dairy, Deli, Baking…) in the order *you* walk your store. The app remembers which category each item belongs to.
- **Households.** Create a household, invite members by email, and share all its lists.
- **Direct sharing.** Share a single list with anyone by email address.
- **Optional cost tracking.** Per-list switch for estimated vs. actual prices and running totals.
- **Gift lists** can group by recipient instead of aisle.
- **Barcode scanning.** Scan products in the store to tick them off (or add them, already bought), with the price if you're tracking costs. Product names come from Open Food Facts and are remembered by your household.
- **Inventories.** Keep track of what's in the freezer or pantry: scan things in, and tick an item to take one out.
- **Store fliers (optional).** Your server can fetch this week's grocery fliers, tag list items that are on sale, and show a searchable deals page.
- **Works offline** in the store; syncs when you're back on signal.

## Architecture

| Part | Tech |
|------|------|
| Android app | Kotlin, Jetpack Compose, Material 3, Room (offline store) |
| Server | [PocketBase](https://pocketbase.io) in Docker (SQLite, auth, realtime) |
| Auth | Email + password (2FA planned) |

See [`docs/DESIGN.md`](docs/DESIGN.md) for the full design.

## Repository layout

```
android/   Android app (Kotlin / Compose)
server/    Docker + PocketBase schema migrations and hooks
docs/      Design documents
```

## Running the server

```bash
cd server
docker compose up -d --build
```

The container listens on `127.0.0.1:18090` only. Put it behind Apache or nginx with HTTPS ([`docs/REVERSE_PROXY.md`](docs/REVERSE_PROXY.md)), then finish setup in the admin UI at `https://<your-domain>/_/`. See [`server/README.md`](server/README.md).

## Getting the app

Larder Lists will be available on [F-Droid](https://f-droid.org) and IzzyOnDroid once the first release is ready. See [`docs/RELEASING.md`](docs/RELEASING.md).


## Privacy

Larder Lists has no ads, analytics or tracking, and no central service: your lists live on the
server you choose. See the [privacy policy](docs/PRIVACY.md). Each server also shows it at
`/privacy`, and you can delete your account in the app (**Account → Delete my account**) or at
your server's `/delete-account` page.

## License

GPL-3.0. See [LICENSE](LICENSE).

## Author

Created by **Stephen Atkins** ([@ThreeHundredBaud](https://github.com/ThreeHundredBaud)).
