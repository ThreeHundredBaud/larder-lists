# Larder Lists — Design

*Author: Stephen Atkins · Started December 2026*

## Goals

- Free and open source (GPL-3.0), Android only.
- Shared lists that several people can add to, remove from, and check off in real time.
- Self-hosted server in a single Docker container.
- Fast, forgiving list editing — the main complaint with existing apps is fiddly item entry.

## Non-goals (v1)

- iOS or web clients.
- Recipes or meal planning.
- Splitting costs between people ("who owes whom").
- Per-store aisle orders (planned for v2).

## List screen

- Each item is **one line**: checkbox, name, sub-item count (e.g. `1/4`), chevron.
- **Sub-items: one level only.** A parent's checkbox is derived from its children:
  empty → dash (some done) → check (all done). Tapping a parent checkbox checks or unchecks all children.
- **Chevron** expands/collapses the sub-list. An expanded sub-list ends with an inline
  "Add to *parent*…" field that stays focused after Enter for rapid entry.
- **Tap checkbox** = bought. **Tap name** = edit (quantity, unit, note, prices, category).
  **Long-press** = drag to reorder (never completes an item). **Swipe** = delete with Undo.
- **Checked items stay in place** with a strikethrough.
- **Category grouping** (per-list toggle): items appear under category headers in the household's
  category order. Empty categories are hidden. Items with no category show under "Uncategorized" at the top.
- Sub-items inherit their parent's category.
- **Gift lists** may group by recipient instead of aisle (same mechanism, different labels).

## Categories

- Belong to a household (or to the list owner when the list has no household), with a user-defined sort order.
- New households get defaults: Produce, Bakery, Deli, Meat and Seafood, Dairy and Eggs, Frozen,
  Baking, Canned and Dry Goods, Snacks, Beverages, Household, Pet, Pharmacy.
- **Item memory:** when an item is filed in a category, the household remembers `lowercase(name) → category`.
  Next time anyone adds that name it's categorised automatically and autocompletes.

## Cost tracking

- Per-list switch. Estimated price on add; actual price on check-off.
- Money stored as **integer cents**. Currency per list (default CAD).
- Totals: estimated vs. spent, per list; later per trip and per gift recipient.

## Accounts and sharing

- Email address is the username; password required. Email verification required before
  invites are claimed. 2FA planned (PocketBase supports OTP/MFA).
- **Households:** owner creates a household and invites members by email. Members see all household lists.
- **Direct shares:** any list can also be shared with individual email addresses.
- **Invites:** an invite to an email with no account stays pending and is claimed once that person
  signs up and verifies their email.
- **Account deletion:** a "Delete my account" option in the app removes the user and their data
  (owned households and lists cascade; memberships and shares are removed).
- **Access rule:** a user can see a list if they own it, belong to its household, or it was shared with them.
  Enforced server-side by PocketBase API rules.

## Data model (PocketBase collections)

| Collection | Fields |
|---|---|
| `users` (built-in auth) | email, password, name, verified |
| `households` | name, owner → users |
| `household_members` | household → households, user → users, role (owner/member) |
| `lists` | name, type (grocery/gift/general), owner → users, household → households (optional), group_by_category, track_costs, currency |
| `list_shares` | list → lists, user → users, role (editor/viewer) |
| `invites` | email, household → households (optional), list → lists (optional), role, invited_by → users |
| `categories` | household → households (optional), owner → users, name, sort_order |
| `items` | list → lists, parent → items (optional), name, quantity (text), unit, note, category → categories, done, done_by → users, done_at, est_price_cents, actual_price_cents, sort_order |
| `item_memory` | household → households, name_key, category → categories |

Deleting a list cascades to its items, shares and invites. Deleting a parent item cascades to its sub-items.

## Sync

- The app keeps a full local copy in Room and treats it as the source of truth for the UI.
- Changes are queued locally and pushed when online; PocketBase realtime subscriptions push others' changes.
- Conflicts: last write wins per field, using the server's `updated` timestamp.
- Deletions are pushed as deletes; the app reconciles on reconnect by comparing record IDs.

## Open questions / TODO

- Enforce the `viewer` role (read-only) for list shares — v1 treats all shares as editors.
- Show co-members' display names (users' view rule currently only allows self).
- Reverse proxy with HTTPS in front of PocketBase for any internet-facing install (Caddy suggested).
- Warn before deleting an account that owns a household others still use (offer to transfer ownership).

## Distribution

F-Droid and IzzyOnDroid only (no Google Play). Dependencies must all be free software. See [`RELEASING.md`](RELEASING.md).
