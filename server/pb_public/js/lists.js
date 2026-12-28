// The lists pages: all your lists, and one list with its aisles, items and sub-items.

import { h, fill, dialog, confirmBox, toast, errorText, plural } from "./dom.js";
import {
  store, allLists, householdName, myHouseholds, categoriesFor, sections, childrenOf, topLevel, itemsOf,
  checkState, inventoryCount, alreadyHave, createList, renameList, deleteList, addItem, updateItem, toggle, deleteItem,
  restoreItems, clearDone, changeCount, defaultHousehold, setDefaultHousehold,
} from "./data.js";

export const TYPES = [
  ["grocery", "🛒", "Grocery"],
  ["gift", "🎁", "Gifts"],
  ["general", "📝", "General"],
  ["inventory", "📦", "Inventory"],
];
export const typeEmoji = (type) => (TYPES.find((t) => t[0] === type) || TYPES[2])[1];
const typeLabel = (type) => (TYPES.find((t) => t[0] === type) || TYPES[2])[2];

function summary(list) {
  const items = topLevel(list.id);
  const bought = items.filter((i) => i.done).length;
  const left = items.length - bought;
  const progress = !items.length ? "Empty"
    : list.type === "inventory" ? plural(items.length, "item")
    : left === 0 ? "All bought" : `${left} to buy`;
  return [typeLabel(list.type), progress, householdName(list.household) && `🏡 ${householdName(list.household)}`]
    .filter(Boolean).join(" · ");
}

function listCard(list, selected) {
  const items = topLevel(list.id);
  const bought = items.filter((i) => i.done).length;
  return h("a", { href: `#/list/${list.id}`, class: selected ? "card list-card selected" : "card list-card" },
    h("span", { class: "badge" }, typeEmoji(list.type)),
    h("span", { class: "grow" },
      h("span", { class: "title" }, list.name),
      h("span", { class: "muted small" }, summary(list)),
      items.length && list.type !== "inventory"
        ? h("span", { class: "progress" }, h("span", { style: { width: `${(100 * bought) / items.length}%` } }))
        : null));
}

/** Your lists, then your inventories ("On hand"). */
function listCards(selectedId) {
  const lists = allLists();
  const shopping = lists.filter((l) => l.type !== "inventory");
  const onHand = lists.filter((l) => l.type === "inventory");
  return [
    shopping.length && onHand.length ? h("h3", { class: "group" }, "Lists") : null,
    shopping.map((l) => listCard(l, l.id === selectedId)),
    onHand.length ? h("div", { class: "group-row" }, h("h3", { class: "group" }, "On hand"),
      store.features.mealIdeas ? h("a", { href: "#/meal-ideas", class: "small" }, "🍳 Meal ideas") : null) : null,
    onHand.map((l) => listCard(l, l.id === selectedId)),
  ];
}

async function newList() {
  const households = myHouseholds();
  const name = h("input", { placeholder: "Groceries", maxlength: 100 });
  let type = "grocery";
  let household = defaultHousehold();
  const choose = (groupName, options, value, set) =>
    h("div", { class: "choices" }, options.map(([v, label]) =>
      h("label", { class: "choice" },
        h("input", { type: "radio", name: groupName, value: v, checked: v === value, onchange: () => set(v) }),
        label)));
  const created = await dialog("New list", (close) => h("form", {
    onsubmit: async (e) => {
      e.preventDefault();
      if (!name.value.trim()) return name.focus();
      try {
        close(await createList(name.value, type, household));
      } catch (err) {
        toast(errorText(err));
      }
    },
  },
  h("label", null, "Name", name),
  h("p", { class: "label" }, "Kind of list"),
  choose("type", TYPES.map(([v, e, l]) => [v, `${e}  ${l}`]), type, (v) => {
    type = v;
    name.placeholder = v === "inventory" ? "Freezer" : v === "gift" ? "Christmas gifts" : "Groceries";
  }),
  households.length ? [
    h("p", { class: "label" }, "Share with"),
    choose("household", [["", "Just me"], ...households.map((x) => [x.id, `🏡 ${x.name}`])], household, (v) => { household = v; }),
  ] : null,
  h("div", { class: "actions" },
    h("button", { type: "button", class: "text", onclick: () => close(null) }, "Cancel"),
    h("button", { type: "submit", class: "primary" }, "Create"))));
  if (created) location.hash = `#/list/${created.id}`;
}

// ---- All lists ---------------------------------------------------------------

export function listsPage() {
  const body = h("div", { class: "cards" });
  const defaultBox = h("div", { class: "default-household" });
  const el = h("div", { class: "page narrow" },
    h("div", { class: "page-head" },
      h("h1", null, "Lists"),
      h("button", { class: "primary", onclick: newList }, "+ New list")),
    body,
    defaultBox);
  const renderDefault = () => {
    const households = myHouseholds();
    if (households.length < 2) return fill(defaultBox);
    const current = defaultHousehold();
    const select = h("select", {
      "aria-label": "Default household",
      onchange: async () => {
        try {
          await setDefaultHousehold(select.value);
          toast(`New lists and recipes now go to ${householdName(select.value)} unless you choose otherwise.`);
        } catch (err) {
          select.value = current;
          toast(errorText(err));
        }
      },
    }, households.map((x) => h("option", { value: x.id, selected: x.id === current }, `🏡 ${x.name}`)));
    fill(defaultBox,
      h("label", null, "⭐ Default household", select),
      h("p", { class: "muted small" }, "New lists and recipes go here unless you choose otherwise, and the phone app follows it too."));
  };
  const update = () => {
    renderDefault();
    const lists = allLists();
    if (!lists.length) {
      fill(body, h("div", { class: "empty" },
        h("p", { class: "big-emoji" }, "🧺"),
        h("p", null, "No lists yet. Start one for groceries, gifts or a freezer."),
        h("button", { class: "primary", onclick: newList }, "Create a list")));
    } else fill(body, listCards(null));
  };
  update();
  return { el, update };
}

// ---- One list ----------------------------------------------------------------

export function listPage(id) {
  const sidebar = h("aside", { class: "sidebar" });
  const head = h("div", { class: "list-head" });
  const content = h("div", { class: "list-items" });
  const footer = h("div", { class: "list-footer" });
  const addInput = h("input", { placeholder: "Add an item", "aria-label": "Add an item", maxlength: 200, autocomplete: "off" });
  const addForm = h("form", {
    class: "add-item",
    onsubmit: async (e) => {
      e.preventDefault();
      const list = store.lists.get(id);
      const name = addInput.value;
      if (!list || !name.trim()) return;
      const have = alreadyHave(list, name);
      if (have.length && !(await confirmBox(`You already have ${name.trim()}`,
        `🏠 ${have.join("; ")}. Add it to ${list.name} anyway?`, "Add anyway"))) {
        addInput.select();
        return;
      }
      addInput.value = "";
      try {
        await addItem(list, name);
      } catch (err) {
        addInput.value = name;
        toast(errorText(err));
      }
      addInput.focus();
    },
  }, addInput, h("button", { class: "primary", type: "submit" }, "Add"));

  const el = h("div", { class: "split" },
    sidebar,
    h("section", { class: "page list-page" }, head, addForm, content, footer));

  const update = () => {
    const list = store.lists.get(id);
    fill(sidebar,
      h("div", { class: "sidebar-head" }, h("a", { href: "#/lists" }, "All lists"),
        h("button", { class: "text", onclick: newList }, "+ New")),
      listCards(id));
    if (!list) {
      fill(head, h("h1", null, "List not found"));
      fill(content, h("p", { class: "muted" }, "It may have been deleted, or it isn't shared with you."));
      fill(footer);
      addForm.hidden = true;
      return;
    }
    addForm.hidden = false;
    addInput.placeholder = list.type === "inventory" ? "Add something you have" : "Add an item";
    renderHead(list);
    renderItems(list);
    renderFooter(list);
  };

  function renderHead(list) {
    const household = householdName(list.household);
    fill(head,
      h("div", { class: "title-row" },
        h("span", { class: "badge" }, typeEmoji(list.type)),
        h("div", { class: "grow" },
          h("h1", null, list.name),
          h("p", { class: "muted small" }, [typeLabel(list.type), household && `🏡 ${household}`].filter(Boolean).join(" · "))),
        menuButton([
          ["Rename list", () => rename(list)],
          list.type !== "inventory" ? ["Clear bought items", () => clearBought(list)] : null,
          ["Delete list", () => remove(list)],
        ])));
  }

  function renderItems(list) {
    const parts = sections(list);
    if (!parts.length) {
      fill(content, h("p", { class: "empty muted" },
        list.type === "inventory" ? "Nothing here yet. Add what's in it." : "Nothing on this list yet."));
      return;
    }
    fill(content, parts.map((s) => h("section", { class: "aisle" },
      s.title ? h("h3", { class: "aisle-title" }, s.title) : null,
      h("ul", { class: "rows" }, s.items.map((item) => itemRow(list, item))))));
  }

  function renderFooter(list) {
    const items = itemsOf(list.id);
    const bought = topLevel(list.id).filter((i) => i.done).length;
    const bits = [];
    if (list.track_costs && list.type !== "inventory") {
      const spent = items.filter((i) => i.done).reduce((sum, i) => sum + (i.actual_price_cents || 0), 0);
      bits.push(`Spent ${money(spent)}`);
    }
    if (bought && list.type !== "inventory") {
      bits.push(h("button", { class: "text", onclick: () => clearBought(list) }, `Clear ${plural(bought, "bought item")}`));
    }
    fill(footer, bits);
  }

  update();
  setTimeout(() => addInput.focus(), 0);
  return { el, update };
}

function money(cents) {
  return (cents / 100).toLocaleString("en-CA", { style: "currency", currency: "CAD" });
}

function itemRow(list, item) {
  const kids = childrenOf(item.id);
  const state = checkState(item, kids);
  const inventory = list.type === "inventory";
  const count = inventory ? inventoryCount(item) : null;
  const details = [
    !inventory && item.quantity ? item.quantity : inventory && count === null ? item.quantity : null,
    kids.length ? `${kids.filter((k) => k.done).length}/${kids.length}` : null,
    list.track_costs && item.actual_price_cents ? money(item.actual_price_cents) : null,
  ].filter(Boolean).join(" · ");

  const control = inventory
    ? h("span", { class: "counter" },
      h("button", { class: "round", title: "Take one out", "aria-label": `Take one ${item.name} out`, onclick: () => take(item) }, "−"),
      h("span", { class: "count" }, count === null ? "·" : String(count)),
      h("button", { class: "round", title: "Add one", "aria-label": `Add one ${item.name}`, onclick: () => run(changeCount(item, 1)) }, "+"))
    : checkbox(state, item.name, () => run(toggle(item)));

  return h("li", { class: state === "all" && !inventory ? "row done" : "row" },
    h("div", { class: "row-main" },
      control,
      h("button", { class: "row-text", onclick: () => editItem(list, item) },
        item.icon ? h("span", { class: "icon" }, item.icon) : null,
        h("span", { class: "grow" },
          h("span", { class: "name" }, item.name),
          item.note ? h("span", { class: "note" }, item.note) : null),
        details ? h("span", { class: "qty" }, details) : null)),
    kids.length ? h("ul", { class: "rows kids" }, kids.map((kid) =>
      h("li", { class: kid.done ? "row kid done" : "row kid" },
        h("div", { class: "row-main" },
          checkbox(kid.done ? "all" : "none", kid.name, () => run(toggle(kid))),
          h("button", { class: "row-text", onclick: () => editItem(list, item) },
            h("span", { class: "grow" },
              h("span", { class: "name" }, kid.name),
              kid.note ? h("span", { class: "note" }, kid.note) : null),
            kid.quantity ? h("span", { class: "qty" }, kid.quantity) : null))))) : null);
}

function checkbox(state, name, onToggle) {
  const box = h("input", { type: "checkbox", class: "check", checked: state === "all", "aria-label": `Bought ${name}`, onchange: onToggle });
  box.indeterminate = state === "partial";
  return box;
}

function run(promise) {
  Promise.resolve(promise).catch((err) => toast(errorText(err)));
}

async function take(item) {
  const count = inventoryCount(item) ?? 1;
  try {
    const removed = await changeCount(item, -1);
    if (Array.isArray(removed)) {
      toast(`${item.name} is all gone`, { label: "Undo", run: () => run(restoreItems(removed)) });
    } else {
      toast(`Took out one ${item.name} · ${count - 1} left`, { label: "Undo", run: () => run(updateItem(store.items.get(item.id), { quantity: item.quantity || "" })) });
    }
  } catch (err) {
    toast(errorText(err));
  }
}

function menuButton(entries) {
  const menu = h("div", { class: "menu", hidden: true });
  const button = h("button", { class: "icon-button", "aria-label": "More", "aria-haspopup": "true" }, "⋮");
  const wrap = h("div", { class: "menu-wrap" }, button, menu);
  const close = () => { menu.hidden = true; document.removeEventListener("click", outside, true); };
  const outside = (e) => { if (!wrap.contains(e.target)) close(); };
  button.addEventListener("click", () => {
    if (!menu.hidden) return close();
    fill(menu, entries.filter(Boolean).map(([label, fn]) => h("button", { onclick: () => { close(); fn(); } }, label)));
    menu.hidden = false;
    document.addEventListener("click", outside, true);
  });
  return wrap;
}
export { menuButton };

async function rename(list) {
  const name = h("input", { value: list.name, maxlength: 100 });
  const value = await dialog("Rename list", (close) => h("form", { onsubmit: (e) => { e.preventDefault(); close(name.value); } },
    h("label", null, "Name", name),
    h("div", { class: "actions" },
      h("button", { type: "button", class: "text", onclick: () => close(null) }, "Cancel"),
      h("button", { type: "submit", class: "primary" }, "Save"))));
  if (value && value.trim() && value.trim() !== list.name) run(renameList(list, value));
}

async function clearBought(list) {
  try {
    const removed = await clearDone(list);
    if (removed.length) toast(`Cleared ${plural(removed.length, "bought item")}`, { label: "Undo", run: () => run(restoreItems(removed)) });
  } catch (err) {
    toast(errorText(err));
  }
}

async function remove(list) {
  const shared = list.household ? " It's deleted for everyone in your household too." : "";
  if (!(await confirmBox(`Delete “${list.name}”?`, `This deletes the list and everything on it.${shared}`, "Delete", { danger: true }))) return;
  try {
    await deleteList(list);
    location.hash = "#/lists";
  } catch (err) {
    toast(errorText(err));
  }
}

/** The details box for an item: name, amount, note, aisle, emoji, price and its sub-items. */
async function editItem(list, item) {
  const inventory = list.type === "inventory";
  const name = h("input", { value: item.name, maxlength: 200 });
  const quantity = h("input", { value: item.quantity || "", maxlength: 50, placeholder: inventory ? "How many (blank for 1)" : "2, 1 kg, a bunch" });
  const note = h("textarea", { rows: 2, maxlength: 1000 }, item.note || "");
  const icon = h("input", { value: item.icon || "", maxlength: 16, class: "emoji-input", placeholder: "🥕" });
  const aisles = categoriesFor(list);
  const aisle = h("select", null,
    h("option", { value: "" }, "No aisle"),
    aisles.map((c) => h("option", { value: c.id, selected: c.id === item.category }, `${c.icon ? c.icon + " " : ""}${c.name}`)));
  const price = h("input", { type: "number", min: "0", step: "0.01", value: item.actual_price_cents ? (item.actual_price_cents / 100).toFixed(2) : "", placeholder: "0.00" });

  const kidsBox = h("ul", { class: "kid-edit" });
  const newKid = h("input", { placeholder: "Add a sub-item (a brand, a size, one of several)", maxlength: 200 });
  const renderKids = () => fill(kidsBox, childrenOf(item.id).map((k) =>
    h("li", null, h("span", { class: "grow" }, k.name + (k.quantity ? ` · ${k.quantity}` : "")),
      h("button", {
        type: "button", class: "text", onclick: async () => {
          try { await deleteItem(k); renderKids(); } catch (err) { toast(errorText(err)); }
        },
      }, "Remove"))));
  renderKids();

  const result = await dialog("Item details", (close) => h("form", {
    onsubmit: (e) => { e.preventDefault(); close("save"); },
  },
  h("div", { class: "two" }, h("label", { class: "emoji-label" }, "Emoji", icon), h("label", { class: "grow" }, "Name", name)),
  h("label", null, inventory ? "How many" : "Amount", quantity),
  h("label", null, "Note", note),
  !inventory && aisles.length ? h("label", null, "Aisle", aisle) : null,
  list.track_costs && !inventory ? h("label", null, "Price paid ($)", price) : null,
  item.parent ? null : [
    h("p", { class: "label" }, "Sub-items"),
    kidsBox,
    h("div", { class: "two" }, newKid, h("button", {
      type: "button", class: "text", onclick: async () => {
        if (!newKid.value.trim()) return;
        try { await addItem(list, newKid.value, item.id); newKid.value = ""; renderKids(); } catch (err) { toast(errorText(err)); }
      },
    }, "Add")),
  ],
  h("div", { class: "actions" },
    h("button", { type: "button", class: "danger-text", onclick: () => close("delete") }, "Delete item"),
    h("span", { class: "grow" }),
    h("button", { type: "button", class: "text", onclick: () => close(null) }, "Cancel"),
    h("button", { type: "submit", class: "primary" }, "Save"))));

  if (result === "delete") {
    try {
      const removed = await deleteItem(item);
      toast(`Deleted ${item.name}`, { label: "Undo", run: () => run(restoreItems(removed)) });
    } catch (err) {
      toast(errorText(err));
    }
    return;
  }
  if (result !== "save") return;
  const patch = {};
  if (name.value.trim() && name.value.trim() !== item.name) patch.name = name.value.trim();
  if (quantity.value.trim() !== (item.quantity || "")) patch.quantity = quantity.value.trim();
  if (note.value.trim() !== (item.note || "")) patch.note = note.value.trim();
  if (icon.value.trim() !== (item.icon || "")) patch.icon = icon.value.trim();
  if (!inventory && aisles.length && aisle.value !== (item.category || "")) patch.category = aisle.value;
  if (list.track_costs && !inventory) {
    const cents = price.value ? Math.round(parseFloat(price.value) * 100) : 0;
    if (cents !== (item.actual_price_cents || 0)) patch.actual_price_cents = cents;
  }
  const current = store.items.get(item.id);
  if (current && Object.keys(patch).length) run(updateItem(current, patch));
}
