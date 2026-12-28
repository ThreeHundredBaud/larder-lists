// Meal ideas: Claude suggests meals made mostly from what's in your pantry and freezer.

import { h, fill, toast, errorText, plural } from "./dom.js";
import { store, allLists, topLevel, mealIdeas } from "./data.js";
import { addToList, DRAFT_KEY } from "./recipes.js";

const MEALS = [["dinner", "🍽️ Dinner"], ["lunch", "🥪 Lunch"], ["breakfast", "🍳 Breakfast"]];
const TIMES = [["fast", "⚡ 15 min or less"], ["30", "⏱️ 30 min or less"], ["long", "🍲 Over 30 min"]];

// Kept while the page is open in this tab, so the ideas are still there after saving one.
const state = { meal: "dinner", time: "30", leftOut: new Set(), ideas: [], open: null };

export function mealIdeasPage() {
  const el = h("div", { class: "page narrow" });
  if (!store.features.mealIdeas) {
    fill(el, h("h1", null, "Meal ideas"),
      h("p", null, "Meal ideas need your Larder server to have an Anthropic API key and a recent update. Ask whoever runs your server."));
    return { el };
  }
  const controls = h("div");
  const error = h("p", { class: "error", role: "alert" });
  const results = h("div", { class: "cards" });
  const busy = h("div", { class: "loading", hidden: true }, h("div", { class: "spinner" }), h("p", null, "Claude is thinking of meals…"));
  const more = h("button", { hidden: true, onclick: () => ask(true) }, "More ideas");

  const inventories = () => allLists().filter((l) => l.type === "inventory");
  const onHand = () => inventories().filter((l) => !state.leftOut.has(l.id))
    .flatMap((l) => topLevel(l.id).map((i) => ({ name: i.name, quantity: i.quantity || "", where: l.name })));

  const chips = (options, value, set) => h("div", { class: "chips" }, options.map(([v, label]) =>
    h("button", { class: v === value ? "chip on" : "chip", onclick: () => { set(v); renderControls(); } }, label)));

  function renderControls() {
    const invs = inventories();
    const items = onHand();
    if (!invs.length) {
      fill(controls, h("p", null, "Meal ideas come from what's in your pantry and freezer. Make an inventory list (like Pantry or Freezer) and add what you have first."));
      return;
    }
    fill(controls,
      h("p", { class: "muted" }, "Claude suggests meals made mostly from what you have. It assumes pantry basics (salt, oil, flour, rice, pasta, spices) " +
        "and fridge staples (onions, garlic, tomatoes, lettuce, sauces, dips and dressings) are in the kitchen too."),
      h("p", { class: "label" }, "Meal"), chips(MEALS, state.meal, (v) => { state.meal = v; }),
      h("p", { class: "label" }, "How long"), chips(TIMES, state.time, (v) => { state.time = v; }),
      invs.length > 1 ? [
        h("p", { class: "label" }, "From"),
        h("div", { class: "chips" }, invs.map((l) => h("button", {
          class: state.leftOut.has(l.id) ? "chip" : "chip on",
          onclick: () => { if (state.leftOut.has(l.id)) state.leftOut.delete(l.id); else state.leftOut.add(l.id); renderControls(); },
        }, `📦 ${l.name} (${topLevel(l.id).length})`))),
      ] : null,
      h("p", null, h("button", { class: "primary big", disabled: !items.length, onclick: () => ask(false) },
        items.length ? `Get ideas from ${plural(items.length, "item")}` : "Nothing on hand to use")),
      h("p", { class: "muted small" }, "Your pantry and freezer items are sent through your Larder server to Anthropic's Claude."));
  }

  async function ask(again) {
    error.textContent = "";
    if (!again) { state.ideas = []; state.open = null; renderIdeas(); }
    busy.hidden = false;
    more.hidden = true;
    try {
      const reply = await mealIdeas({ items: onHand(), meal: state.meal, time: state.time, avoid: state.ideas.map((i) => i.title) });
      const found = (reply.ideas || []).filter((i) => i && i.title && !state.ideas.some((o) => o.title.toLowerCase() === i.title.toLowerCase()));
      if (!found.length && !state.ideas.length) error.textContent = "Claude didn't come up with anything. Try again, or another meal or time.";
      state.ideas.push(...found);
    } catch (err) {
      error.textContent = errorText(err);
    }
    busy.hidden = true;
    renderIdeas();
  }

  function asRecipe(idea) {
    return {
      id: "", household: "", title: idea.title, icon: idea.emoji || "", servings: idea.servings || "", prep_time: "",
      cook_time: idea.total_time || "", ingredients: (idea.ingredients || []).filter((i) => i && i.name),
      steps: (idea.steps || []).filter(Boolean), notes: idea.summary || "", source: "Meal idea from Claude",
      tags: (idea.tags || []).join(", "),
    };
  }

  function renderIdeas() {
    fill(results, state.ideas.map((idea) => {
      const open = state.open === idea.title;
      const need = idea.also_need || [];
      const ingLine = (i) => [i.quantity, i.name].filter(Boolean).join(" ") + (i.note ? ` (${i.note})` : "");
      return h("section", { class: "card idea" },
        h("button", { class: "idea-head", onclick: () => { state.open = open ? null : idea.title; renderIdeas(); } },
          h("span", { class: "badge" }, idea.emoji || "🍲"),
          h("span", { class: "grow" },
            h("span", { class: "title" }, idea.title),
            h("span", { class: "muted small" }, [idea.total_time, idea.servings && `Serves ${idea.servings}`].filter(Boolean).join(" · "))),
          h("span", { class: "muted" }, open ? "▲" : "▼")),
        idea.summary ? h("p", null, idea.summary) : null,
        (idea.uses || []).length ? h("p", { class: "small uses" }, "Uses: " + idea.uses.join(", ")) : null,
        h("p", { class: need.length ? "small need" : "small uses" }, need.length ? "You'd also need: " + need.join(", ") : "✓ Nothing else to buy"),
        open ? [
          h("div", { class: "recipe-layout idea-recipe" },
            h("div", null, h("h3", null, "Ingredients"), h("ul", null, (idea.ingredients || []).map((i) => h("li", null, ingLine(i))))),
            h("div", null, h("h3", null, "Method"), h("ol", { class: "steps" }, (idea.steps || []).map((s) => h("li", null, s))))),
          h("div", { class: "head-actions" },
            h("button", { class: "primary", onclick: () => {
              sessionStorage.setItem(DRAFT_KEY, JSON.stringify(asRecipe(idea)));
              location.hash = "#/recipes/new";
            } }, "Save as recipe"),
            need.length ? h("button", { onclick: () => addToList(asRecipe(idea), need.map((n) => ({ name: n, quantity: "", note: "" }))) },
              "Add what's missing to a list") : null),
        ] : null);
    }));
    more.hidden = !state.ideas.length;
  }

  fill(el,
    h("div", { class: "page-head" }, h("h1", null, "🍳 Meal ideas"), h("a", { href: "#/lists" }, "← Lists")),
    controls, error, results, busy, h("p", null, more));
  renderControls();
  renderIdeas();
  return { el, update: renderControls };
}
