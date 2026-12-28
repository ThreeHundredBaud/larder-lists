// The web app: sign-in, the header, and moving between pages (#/lists, #/list/<id>, #/recipes, …).

import { pb, ApiError } from "./pb.js";
import { h, fill, errorText, hideOldToast } from "./dom.js";
import { store, load, reset, onChange } from "./data.js";
import { listsPage, listPage } from "./lists.js";
import { recipesPage, recipePage, recipeEditPage, recipeReadPage } from "./recipes.js";
import { mealIdeasPage } from "./meals.js";

const root = document.getElementById("app");
let current = null; // the page showing: { el, update(), destroy() }
let unsubscribe = null;

const routes = [
  [/^#?\/?$/, () => listsPage()],
  [/^#\/lists$/, () => listsPage()],
  [/^#\/list\/([a-z0-9]+)$/, (id) => listPage(id)],
  [/^#\/recipes$/, () => recipesPage()],
  [/^#\/recipes\/new$/, () => recipeEditPage(null)],
  [/^#\/recipes\/read$/, () => recipeReadPage()],
  [/^#\/recipe\/([a-z0-9]+)$/, (id) => recipePage(id)],
  [/^#\/recipe\/([a-z0-9]+)\/edit$/, (id) => recipeEditPage(id)],
  [/^#\/meal-ideas$/, () => mealIdeasPage()],
];

function section() {
  return location.hash.startsWith("#/recipe") || location.hash.startsWith("#/meal") ? "recipes" : "lists";
}

function route() {
  if (!pb.signedIn) return showSignIn();
  if (!store.loaded) return;
  if (current && current.destroy) current.destroy();
  const hash = location.hash || "#/lists";
  let page = null;
  for (const [pattern, make] of routes) {
    const m = hash.match(pattern);
    if (m) { page = make(...m.slice(1)); break; }
  }
  if (!page) page = listsPage();
  current = page;
  hideOldToast();
  fill(root, header(), h("main", { id: "main" }, page.el));
  window.scrollTo(0, 0);
}

function header() {
  const tab = (href, label, name) =>
    h("a", { href, class: section() === name ? "tab active" : "tab" }, label);
  return h("header", { class: "bar" },
    h("a", { href: "#/lists", class: "brand" }, "🫙", h("span", { class: "brand-name" }, " Larder Lists")),
    h("nav", null, tab("#/lists", "🛒 Lists", "lists"), tab("#/recipes", "📖 Recipes", "recipes")),
    h("div", { class: "who" },
      h("span", { class: "who-name" }, pb.user?.name || pb.user?.email || ""),
      h("button", { class: "text on-bar", onclick: signOut }, "Sign out")));
}

function signOut() {
  pb.signOut();
  reset();
  if (unsubscribe) unsubscribe();
  unsubscribe = null;
  location.hash = "";
  showSignIn();
}

// ---- Signing in --------------------------------------------------------------

async function showSignIn(message) {
  if (current && current.destroy) current.destroy();
  current = null;
  const server = location.host;
  const email = h("input", { type: "email", autocomplete: "username", required: true, placeholder: "you@example.com" });
  const password = h("input", { type: "password", autocomplete: "current-password", required: true });
  const error = h("p", { class: "error", role: "alert" }, message || "");
  const button = h("button", { class: "primary big", type: "submit" }, "Sign in");
  // "who runs this server": filled in with their email once the server says it.
  const contacts = [];
  const contact = () => {
    const el = h("span", null, "the person who runs this server");
    contacts.push(el);
    return el;
  };

  const form = h("form", {
    class: "signin-form",
    onsubmit: async (e) => {
      e.preventDefault();
      button.disabled = true;
      error.textContent = "";
      try {
        await pb.signIn(email.value.trim(), password.value);
        password.value = "";
        await start();
      } catch (err) {
        error.textContent = err instanceof ApiError && err.status === 400
          ? "That email and password didn't work. Check them and try again."
          : errorText(err);
        button.disabled = false;
      }
    },
  },
  h("label", null, "Email", email),
  h("label", null, "Password", password),
  error,
  button);

  fill(root,
    h("header", { class: "bar" }, h("span", { class: "brand" }, "🫙 Larder Lists"), h("span", { class: "bar-server" }, server)),
    h("main", { class: "signin" },
      h("section", { class: "card signin-card" },
        h("h1", null, "Sign in"),
        h("p", { class: "muted" }, "Your shared grocery lists, gift lists, inventories and recipes, on ", h("strong", null, server), "."),
        form,
        h("p", { class: "muted small" },
          "Use the same email and password as in the Larder Lists app. No account yet? Create one in the app, ",
          "or ask ", contact(), ".")),
      h("section", { class: "about" },
        h("h2", null, "About this server"),
        h("p", null,
          "This is a Larder Lists server. Larder Lists is a free, open-source app for shared grocery lists, gift lists, ",
          "inventories and recipes. Everything you save here stays on this server, run by ", contact(), "."),
        h("ul", { class: "links" },
          h("li", null, h("a", { href: "/privacy" }, "Privacy policy")),
          h("li", null, h("a", { href: "/delete-account" }, "Delete your account")),
          h("li", null, h("a", { href: "https://github.com/ThreeHundredBaud/larder-lists/releases", rel: "noopener" }, "Get the Android app")),
          h("li", null, h("a", { href: "https://github.com/ThreeHundredBaud/larder-lists", rel: "noopener" }, "Source code"))))));

  // Who runs the server, from its settings.
  pb.send("GET", "/api/larder/features").then((f) => {
    if (f && f.contact) for (const el of contacts) fill(el, h("a", { href: `mailto:${f.contact}` }, f.contact));
  }).catch(() => {});
  email.focus();
}

// ---- Starting ----------------------------------------------------------------

async function start() {
  fill(root, h("header", { class: "bar" }, h("span", { class: "brand" }, "🫙 Larder Lists")),
    h("main", { class: "loading" }, h("div", { class: "spinner" }), h("p", null, "Loading your lists…")));
  try {
    await pb.refresh();
    await load();
  } catch (err) {
    if (!pb.signedIn) return showSignIn("Your sign-in ran out. Please sign in again.");
    fill(root, h("main", { class: "loading" },
      h("p", { class: "error" }, "Couldn't load your lists: " + errorText(err)),
      h("button", { class: "primary", onclick: () => start() }, "Try again")));
    return;
  }
  if (unsubscribe) unsubscribe();
  unsubscribe = onChange(() => {
    if (current && current.update) current.update();
  });
  route();
}

pb.onSignedOut = () => {
  reset();
  showSignIn("Your sign-in ran out. Please sign in again.");
};

window.addEventListener("hashchange", route);

// Keep the sign-in fresh while the page stays open (a tablet on the wall, a tab left open).
setInterval(() => { if (pb.signedIn) pb.refresh().catch(() => {}); }, 6 * 60 * 60 * 1000);

if (pb.signedIn) start(); else showSignIn();
