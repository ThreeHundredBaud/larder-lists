# Larder Lists privacy policy

*Last updated December 28, 2026*

Larder Lists is a free, open-source app for shared grocery lists, gift lists and inventories. It's
made by Stephen Atkins. This page explains what the app stores, where, and how to delete it.

## The short version

- Your lists live on **a Larder Lists server that you choose** when you sign in. That's usually one
  run by you, your family or a friend. The app's author doesn't run a central service and doesn't
  receive your data.
- There are **no ads, no analytics and no tracking**, and nothing is sold.
- You can **delete your account** at any time, in the app or on your server's web page.

## Who has your data

Larder Lists has no central service. When you sign in, you type in the address of a Larder Lists
server, and everything you save goes there. Whoever runs that server can see what's stored on it, in
the same way the owner of an email server could. If you're not sure who runs yours, ask the person
who gave you its address.

Each server has its own copy of this policy at `/privacy` (for example
`https://larder.example.com/privacy`), with a contact for whoever runs it.

## What's stored on your server

- **Your account:** your name, your email address and your password. The password is stored only in
  scrambled (hashed) form, so nobody can read it.
- **What you put in the app:** lists, items, quantities, notes, prices, aisles, emoji, inventories,
  the products you've scanned (barcode numbers, names and the last price you paid), and your saved
  recipes, with any photos you add to them.
- **Sharing:** the households you're in and who's in them, the lists you've shared and with whom,
  and the email addresses of people you've invited.
- **Store fliers (if your server has them turned on):** your household's postal code and choice of
  stores, if its owner has set them.

Your phone keeps a copy of your lists, your recipes and their photos, and this week's flier deals so
the app works without a signal, plus a sign-in key for your server. These are removed when you sign out or uninstall the app.

If you use Larder Lists in a web browser (your server's own address), the browser keeps your
sign-in key until you sign out. Your lists and recipes are shown from your server and aren't kept in
the browser.

## What leaves your server or phone

Larder Lists only talks to other services for these features, and only when they're used:

- **Barcode lookups (Open Food Facts).** When you scan a product that your household hasn't scanned
  before, your phone sends its barcode number to [Open Food Facts](https://world.openfoodfacts.org/)
  to look up its name. Nothing else about you is sent, though, like any website, Open Food Facts
  sees your phone's internet address.
- **Store fliers (Flipp).** If your server's owner has turned fliers on, the server sends a postal
  code (the server's own, or your household's) to Flipp to fetch the local fliers. When you open a
  flier or a product picture in the app, your phone loads the pictures from Flipp's image server,
  which sees your phone's internet address.
- **Recipe import, Fill in with Claude and Meal ideas (Anthropic).** If your server's owner has turned it on,
  what you choose to have read is sent through your server to Anthropic's Claude service: for
  import, a PDF or text and your aisle names, to make a shopping list; for **Fill in with Claude**,
  photos of book pages, a PDF, pasted text, or a web page, to fill in a recipe; for **Meal ideas**,
  the names and amounts of the things in your pantry and freezer lists, to suggest meals. For a web page, your
  server fetches the page itself (so that site sees your server's internet address, not your
  phone's), and your phone then downloads the page's photo, if it has one. Nothing is sent unless
  you use one of these.

**Sending a recipe.** When you choose **Send as text** or **Send as PDF** on a recipe, the app hands
it to the app you pick (your email, messages, and so on), and that app sends it. Larder Lists
doesn't send it anywhere itself, and the people you send it to don't need the app or an account.

The camera is used only to read barcodes while the scanner is open. Camera pictures aren't saved or
sent anywhere. A recipe photo is one you choose from your phone's pictures; it's shrunk and stored on
your server, where only you (or your household, for a household's recipe) can see it.

## Deleting your account

You can delete your account at any time:

- **In the app:** go to **Account → Delete my account**.
- **On the web:** go to your server's `/delete-account` page (for example
  `https://larder.example.com/delete-account`) and sign in with your email and password. You don't
  need the app for this.

When you delete your account, it's deleted straight away, along with your personal lists, your
remembered products and your place in any households. Things you share with other people stay with
them: a household you own passes to its longest-standing other member (or is deleted if you're the
only one in it), and the lists, aisles and recipes you made in a shared household stay with that
household.

Whoever runs your server may keep backups for a while. For example, the backups described in Larder
Lists' server instructions are kept for 14 days and then deleted.

## Children

Larder Lists isn't directed at children under 13, and the people who run servers shouldn't knowingly
create accounts for them.

## Changes

If this policy changes, the new version will be posted here with a new date, and in the app's source
code at <https://github.com/ThreeHundredBaud/larder-lists>.

## Contact

For questions about the app, contact Stephen Atkins at
[threehundredbaud@jackpoint.ca](mailto:threehundredbaud@jackpoint.ca) or open an issue on
[GitHub](https://github.com/ThreeHundredBaud/larder-lists/issues). For questions about the data on
your server, contact whoever runs it (see its `/privacy` page).
