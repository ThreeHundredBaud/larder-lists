// Everything the signed-in person can see, kept up to date with live updates, plus the changes the
// web app makes. Records are kept as the server sends them (snake_case fields), like the API.

import { pb, newId } from "./pb.js";

const COLLECTIONS = ["households", "household_members", "lists", "items", "categories", "recipes"];

export const store = {
  loaded: false,
  households: new Map(),
  household_members: new Map(),
  lists: new Map(),
  items: new Map(),
  categories: new Map(),
  recipes: new Map(),
  features: {},
  listeners: new Set(),
};

let emitQueued = false;

/** Tells the screens something changed (at most once per frame). */
export function changed() {
  if (emitQueued) return;
  emitQueued = true;
  requestAnimationFrame(() => {
    emitQueued = false;
    for (const fn of store.listeners) fn();
  });
}

export function onChange(fn) {
  store.listeners.add(fn);
  return () => store.listeners.delete(fn);
}

/** Loads everything and starts listening for changes made on phones and in other tabs. */
export async function load() {
  const [features, ...all] = await Promise.all([
    pb.send("GET", "/api/larder/features").catch(() => ({})),
    ...COLLECTIONS.map((c) => pb.listAll(c).catch((err) => {
      // A server without recipes yet: everything else still works.
      if (c === "recipes" && err.status === 404) return [];
      throw err;
    })),
  ]);
  store.features = features || {};
  COLLECTIONS.forEach((c, i) => {
    store[c] = new Map(all[i].map((r) => [r.id, r]));
  });
  store.loaded = true;
  pb.openRealtime(store.features.recipes ? COLLECTIONS : COLLECTIONS.filter((c) => c !== "recipes"), applyLive, reloadQuietly);
  changed();
}

function applyLive(collection, action, record) {
  const map = store[collection];
  if (!map || !record) return;
  if (action === "delete") map.delete(record.id);
  else map.set(record.id, record);
  changed();
}

/** After live updates were down for a while: fetch everything again. */
async function reloadQuietly() {
  try {
    const all = await Promise.all(COLLECTIONS.map((c) => pb.listAll(c).catch(() => null)));
    COLLECTIONS.forEach((c, i) => { if (all[i]) store[c] = new Map(all[i].map((r) => [r.id, r])); });
    changed();
  } catch (_) { /* tried again next time */ }
}

export function reset() {
  for (const c of COLLECTIONS) store[c] = new Map();
  store.loaded = false;
}

// ---- Reading -----------------------------------------------------------------

export const nameKey = (name) => String(name || "").trim().toLowerCase();

export function householdName(id) {
  return id ? store.households.get(id)?.name || "" : "";
}

/** Your households, oldest first (you only see the ones you're in). */
export function myHouseholds() {
  return [...store.households.values()].sort((a, b) => (a.created || "").localeCompare(b.created || "") || a.name.localeCompare(b.name));
}

/** Your default household: the one you chose if you're still in it, else your oldest, else "" (just you). */
export function defaultHousehold() {
  const chosen = pb.user?.default_household;
  const mine = myHouseholds();
  return (mine.find((h) => h.id === chosen) || mine[0])?.id || "";
}

/** Makes [id] your default household, on your account so the phone app follows too. */
export async function setDefaultHousehold(id) {
  const user = await pb.update("users", pb.user.id, { default_household: id });
  pb.saveAuth(pb.token, user);
  changed();
}

export function allLists() {
  return [...store.lists.values()].sort((a, b) => (a.created || "").localeCompare(b.created || ""));
}

/** Aisles for a list: its household's, or your own for a personal list, in their order. */
export function categoriesFor(list) {
  const household = list.household || "";
  return [...store.categories.values()]
    .filter((c) => (c.household || "") === household)
    .sort((a, b) => (a.sort_order || 0) - (b.sort_order || 0));
}

export function itemsOf(listId) {
  return [...store.items.values()].filter((i) => i.list === listId);
}

export function topLevel(listId) {
  return itemsOf(listId).filter((i) => !i.parent).sort((a, b) => (a.sort_order || 0) - (b.sort_order || 0));
}

export function childrenOf(itemId) {
  return [...store.items.values()].filter((i) => i.parent === itemId).sort((a, b) => (a.sort_order || 0) - (b.sort_order || 0));
}

/** Aisle sections for a list, like the phone: unfiled items first, then each aisle in order. */
export function sections(list) {
  let items = topLevel(list.id);
  // Pantries and freezers read A to Z.
  if (list.type === "inventory") {
    items = [...items].sort((a, b) => a.name.trim().localeCompare(b.name.trim(), undefined, { sensitivity: "base" }) || (a.sort_order || 0) - (b.sort_order || 0));
  }
  if (!list.group_by_category) return items.length ? [{ title: null, category: null, items }] : [];
  const cats = categoriesFor(list);
  const known = new Set(cats.map((c) => c.id));
  const out = [];
  const unfiled = items.filter((i) => !i.category || !known.has(i.category));
  if (unfiled.length) out.push({ title: "Uncategorized", category: null, items: unfiled });
  for (const c of cats) {
    const inAisle = items.filter((i) => i.category === c.id);
    if (inAisle.length) out.push({ title: c.name, category: c.id, items: inAisle });
  }
  return out;
}

/** "none", "partial" or "all": what a row's checkbox shows. */
export function checkState(item, kids) {
  if (!kids.length) return item.done ? "all" : "none";
  const done = kids.filter((k) => k.done).length;
  return done === 0 ? "none" : done === kids.length ? "all" : "partial";
}

/** How many are on hand in an inventory: blank means 1, "3" means 3, anything else is not a count. */
export function inventoryCount(item) {
  const q = String(item.quantity || "").trim();
  if (!q) return 1;
  return /^\d+$/.test(q) && +q > 0 ? +q : null;
}

/** The aisle (and emoji) this name had last time, on any list with the same aisles. */
export function remembered(list, name) {
  const key = nameKey(name);
  const aisles = new Set(categoriesFor(list).map((c) => c.id));
  let best = null;
  for (const i of store.items.values()) {
    if (i.parent || nameKey(i.name) !== key) continue;
    if (!best || (i.updated || "") > (best.updated || "")) best = i;
  }
  return {
    category: best && aisles.has(best.category) ? best.category : "",
    icon: best ? best.icon || "" : "",
  };
}

export function recipesSorted() {
  return [...store.recipes.values()].sort((a, b) => a.title.localeCompare(b.title));
}

export function tagsOf(recipe) {
  return String(recipe.tags || "").split(",").map((t) => t.trim()).filter(Boolean);
}

// ---- Changing ----------------------------------------------------------------
// Changes go to the server first (it checks they're allowed); the reply updates what's shown, and
// the same change arrives on phones through their live updates.

function keep(collection, record) {
  store[collection].set(record.id, record);
  changed();
  return record;
}

/** Shows a change straight away, then puts it back if the server refuses it. */
async function optimistic(collection, id, patch) {
  const before = store[collection].get(id);
  if (!before) return;
  store[collection].set(id, { ...before, ...patch });
  changed();
  try {
    keep(collection, await pb.update(collection, id, patch));
  } catch (err) {
    store[collection].set(id, before);
    changed();
    throw err;
  }
}

export async function createList(name, type, household) {
  return keep("lists", await pb.create("lists", {
    id: newId(),
    name: name.trim(),
    type,
    owner: pb.user.id,
    household: household || "",
    group_by_category: type === "grocery",
    track_costs: false,
    currency: "CAD",
  }));
}

export async function renameList(list, name) {
  return optimistic("lists", list.id, { name: name.trim() });
}

export async function deleteList(list) {
  await pb.remove("lists", list.id);
  store.lists.delete(list.id);
  for (const i of itemsOf(list.id)) store.items.delete(i.id);
  changed();
}

export async function addItem(list, name, parentId = "") {
  const clean = name.trim();
  if (!clean) return null;
  const siblings = parentId ? childrenOf(parentId) : topLevel(list.id);
  const memory = parentId ? { category: "", icon: "" } : remembered(list, clean);
  const record = await pb.create("items", {
    id: newId(),
    list: list.id,
    parent: parentId || "",
    name: clean,
    quantity: "",
    note: "",
    category: memory.category,
    icon: memory.icon,
    done: false,
    sort_order: Math.max(0, ...siblings.map((s) => s.sort_order || 0)) + 1,
  });
  keep("items", record);
  // A new, unbought sub-item means its parent isn't fully bought any more.
  if (parentId && store.items.get(parentId)?.done) await optimistic("items", parentId, { done: false });
  return record;
}

export async function updateItem(item, patch) {
  return optimistic("items", item.id, patch);
}

/** Ticks or unticks an item, following the phone's rules for items with sub-items. */
export async function toggle(item) {
  if (item.parent) {
    const parent = store.items.get(item.parent);
    const kids = childrenOf(item.parent);
    const nowDone = !item.done;
    await optimistic("items", item.id, { done: nowDone });
    if (parent) {
      const allDone = kids.every((k) => (k.id === item.id ? nowDone : k.done));
      if (parent.done !== allDone) await optimistic("items", parent.id, { done: allDone });
    }
    return;
  }
  const kids = childrenOf(item.id);
  if (!kids.length) return optimistic("items", item.id, { done: !item.done });
  const target = checkState(item, kids) !== "all";
  await Promise.all([item, ...kids].filter((i) => i.done !== target).map((i) => optimistic("items", i.id, { done: target })));
}

/** Deletes an item and its sub-items. Returns them, for Undo. */
export async function deleteItem(item) {
  const gone = [item, ...childrenOf(item.id)];
  await pb.remove("items", item.id); // the server deletes the sub-items with it
  for (const i of gone) store.items.delete(i.id);
  changed();
  return gone;
}

/** Puts back deleted items (Undo). */
export async function restoreItems(items) {
  const parents = items.filter((i) => !i.parent);
  const kids = items.filter((i) => i.parent);
  for (const i of [...parents, ...kids]) {
    const { collectionId, collectionName, created, updated, expand, ...fields } = i;
    keep("items", await pb.create("items", fields));
  }
}

/** Removes bought items (and bought sub-items). Returns what was removed, for Undo. */
export async function clearDone(list) {
  const items = itemsOf(list.id);
  const doneParents = new Set(items.filter((i) => !i.parent && i.done).map((i) => i.id));
  const removed = items.filter((i) => i.done || doneParents.has(i.parent));
  // Deleting a parent deletes its sub-items too, so only send what's left after that.
  const toSend = removed.filter((i) => !i.parent || !doneParents.has(i.parent));
  await Promise.all(toSend.map((i) => pb.remove("items", i.id)));
  for (const i of removed) store.items.delete(i.id);
  changed();
  return removed;
}

/** Inventory: one more, or one fewer (deleting it at none). */
export async function changeCount(item, by) {
  const now = inventoryCount(item) ?? 1;
  const next = now + by;
  if (next <= 0) return deleteItem(item);
  return optimistic("items", item.id, { quantity: next <= 1 ? "" : String(next) });
}

/** Adds some of a recipe's ingredients to a list, in their usual aisles, with a "For …" note. */
export async function addRecipeToList(list, recipe, ingredients) {
  let order = Math.max(0, ...topLevel(list.id).map((s) => s.sort_order || 0));
  for (const ing of ingredients) {
    const memory = remembered(list, ing.name);
    keep("items", await pb.create("items", {
      id: newId(),
      list: list.id,
      parent: "",
      name: ing.name,
      quantity: ing.quantity || "",
      note: [ing.note, `For ${recipe.title}`].filter(Boolean).join(" · "),
      category: memory.category,
      icon: memory.icon,
      done: false,
      sort_order: ++order,
    }));
  }
}

// ---- Recipes -------------------------------------------------------------------

/** Saves a new recipe (no id yet in the store) or changes to one. Returns the saved record. */
export async function saveRecipe(id, fields, household) {
  const body = {
    title: fields.title.trim(),
    icon: fields.icon.trim(),
    servings: fields.servings.trim(),
    prep_time: fields.prep_time.trim(),
    cook_time: fields.cook_time.trim(),
    ingredients: fields.ingredients
      .map((i) => ({ name: i.name.trim(), quantity: i.quantity.trim(), note: i.note.trim() }))
      .filter((i) => i.name),
    steps: fields.steps.map((s) => s.trim()).filter(Boolean),
    notes: fields.notes.trim(),
    source: fields.source.trim(),
    tags: fields.tags.split(",").map((t) => t.trim()).filter(Boolean).join(", "),
  };
  if (store.recipes.has(id)) return keep("recipes", await pb.update("recipes", id, body));
  return keep("recipes", await pb.create("recipes", { ...body, id, owner: pb.user.id, household: household || "" }));
}

export async function setRecipePhoto(id, blob) {
  return keep("recipes", await pb.uploadFile("recipes", id, "photo", blob, "photo.jpg"));
}

export async function removeRecipePhoto(id) {
  return keep("recipes", await pb.update("recipes", id, { photo: "" }));
}

/** Has the server download a web page's photo for the recipe. */
export async function setRecipePhotoFromUrl(id, url) {
  await pb.send("POST", "/api/larder/recipe-photo-from-url", { recipe: id, url });
  keep("recipes", await pb.send("GET", `/api/collections/recipes/records/${id}`));
}

export async function deleteRecipe(recipe) {
  await pb.remove("recipes", recipe.id);
  store.recipes.delete(recipe.id);
  changed();
}

/** Meal ideas from what's on hand: { items: [{ name, quantity, where }], meal, time, avoid }. */
export async function mealIdeas(body) {
  return pb.send("POST", "/api/larder/meal-ideas", body);
}

/** Has Claude read a recipe: { url } or { images: [base64…] } or { pdf } or { text }. */
export async function readRecipe(body) {
  return pb.send("POST", "/api/larder/read-recipe", body);
}

// ---- Already at home ---------------------------------------------------
// The same rules as the app's OnHand: "Bacon" finds "Maple bacon", and "Maple Leaf Bacon 375 g" finds "Bacon".

const FILLER = new Set(["a", "an", "and", "the", "of", "with", "in", "for", "or", "fresh", "frozen", "organic",
  "pack", "package", "family", "size", "value", "large", "small", "medium", "g", "kg", "ml", "l", "lb", "lbs", "oz", "pk", "ct"]);

function singular(w) {
  if (w.length > 4 && w.endsWith("ies")) return w.slice(0, -3) + "y";
  if (w.length > 4 && (w.endsWith("oes") || w.endsWith("ches") || w.endsWith("shes"))) return w.slice(0, -2);
  if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) return w.slice(0, -1);
  return w;
}

function nameWords(name) {
  return new Set(String(name).toLowerCase().split(/[^\p{L}]+/u).filter((w) => w.length > 1 && !FILLER.has(w)).map(singular));
}

export function sameThing(a, b) {
  const wa = nameWords(a), wb = nameWords(b);
  if (!wa.size || !wb.size) return false;
  const all = (x, y) => [...x].every((w) => y.has(w));
  return all(wa, wb) || all(wb, wa);
}

/** What the household of a shopping list already has of this name: ["Maple bacon: 2 in Freezer"]. */
export function alreadyHave(list, name) {
  if (list.type === "inventory") return [];
  const household = list.household || "";
  const inventories = new Map(allLists()
    .filter((l) => l.type === "inventory" && (l.household || "") === household).map((l) => [l.id, l]));
  return [...store.items.values()]
    .filter((i) => !i.parent && !i.done && inventories.has(i.list) && sameThing(name, i.name))
    .sort((a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase()))
    .map((i) => `${i.name}: ${inventoryCount(i) ?? String(i.quantity || "").trim()} in ${inventories.get(i.list).name}`);
}
