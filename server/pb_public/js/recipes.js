// The recipes pages: the recipe holder, one recipe, the recipe form, and Fill in with Claude.

import { pb, newId } from "./pb.js";
import { h, fill, dialog, confirmBox, toast, errorText, plural } from "./dom.js";
import {
  store, recipesSorted, tagsOf, householdName, myHouseholds, defaultHousehold, allLists, saveRecipe, setRecipePhoto,
  removeRecipePhoto, setRecipePhotoFromUrl, deleteRecipe, addRecipeToList, readRecipe,
} from "./data.js";
import { recipePhoto, pageForReading, blobToBase64, previewUrl } from "./images.js";
import { typeEmoji } from "./lists.js";

export const DRAFT_KEY = "larder.recipeDraft";
const DEFAULT_EMOJI = "🍲";
const MAX_PAGES = 8;
const MAX_PDF_BYTES = 7 * 1024 * 1024;

const emojiOf = (r) => r.icon || DEFAULT_EMOJI;

/** "Serves 4 · Prep 15 min · Cook 1 hr". */
function summary(r) {
  return [
    r.servings && (/^\d/.test(r.servings) ? `Serves ${r.servings}` : r.servings),
    r.prep_time && `Prep ${r.prep_time}`,
    r.cook_time && `Cook ${r.cook_time}`,
  ].filter(Boolean).join(" · ");
}

const ingredientLine = (i) => [i.quantity, i.name].filter(Boolean).join(" ") + (i.note ? ` (${i.note})` : "");

/** The recipe as plain text, the same as the phone app's "Send as text". */
export function recipeText(r) {
  const lines = [[r.icon, r.title].filter(Boolean).join(" ")];
  if (summary(r)) lines.push(summary(r));
  const ingredients = r.ingredients || [];
  const steps = r.steps || [];
  if (ingredients.length) lines.push("", "INGREDIENTS", ...ingredients.map((i) => "• " + ingredientLine(i)));
  if (steps.length) lines.push("", "METHOD", ...steps.map((s, n) => `${n + 1}. ${s}`));
  if (r.notes) lines.push("", "NOTES", r.notes.trim());
  if (r.source) lines.push("", `From: ${r.source.trim()}`);
  lines.push("", "Sent from Larder Lists");
  return lines.join("\n");
}

/** An <img> for a recipe's photo (loaded once a file token is to hand), or its emoji. */
function photoOrEmoji(r, cls) {
  if (!r.photo) return h("span", { class: `badge ${cls}-emoji` }, emojiOf(r));
  const img = h("img", { class: cls, alt: r.title, loading: "lazy" });
  pb.getFileToken()
    .then((token) => { img.src = pb.fileUrl("recipes", r.id, r.photo, token, "1200x0"); })
    .catch(() => img.replaceWith(h("span", { class: `badge ${cls}-emoji` }, emojiOf(r))));
  return img;
}

const canRead = () => !!store.features.recipeRead;

// ---- The recipe holder -------------------------------------------------------------

export function recipesPage() {
  let query = "";
  let tag = null;
  const search = h("input", {
    type: "search", placeholder: "Search recipes or ingredients", "aria-label": "Search recipes",
    oninput: () => { query = search.value; renderGrid(); },
  });
  const chips = h("div", { class: "chips" });
  const grid = h("div", { class: "recipe-grid" });
  const note = h("p", { class: "muted small", hidden: true });
  const el = h("div", { class: "page" },
    h("div", { class: "page-head" },
      h("h1", null, "Recipes"),
      h("div", { class: "head-actions" },
        store.features.mealIdeas ? h("a", { class: "button", href: "#/meal-ideas" }, "🍳 Meal ideas") : null,
        canRead() ? h("a", { class: "button", href: "#/recipes/read" }, "✨ Fill in with Claude") : null,
        h("a", { class: "button primary", href: "#/recipes/new" }, "+ New recipe"))),
    note,
    h("div", { class: "filters" }, search, chips),
    grid);

  function renderChips() {
    const tags = [...new Map(recipesSorted().flatMap(tagsOf).map((t) => [t.toLowerCase(), t])).values()]
      .sort((a, b) => a.localeCompare(b));
    fill(chips, tags.map((t) => h("button", {
      class: tag && tag.toLowerCase() === t.toLowerCase() ? "chip on" : "chip",
      onclick: () => { tag = tag && tag.toLowerCase() === t.toLowerCase() ? null : t; renderChips(); renderGrid(); },
    }, t)));
  }

  function renderGrid() {
    const all = recipesSorted();
    if (!store.features.recipes) {
      note.hidden = false;
      note.textContent = "Your Larder server needs an update before recipes can be kept here.";
    }
    if (!all.length) {
      fill(grid, h("div", { class: "empty" },
        h("p", { class: "big-emoji" }, "📖"),
        h("p", null, "No recipes yet. Paste one from a web page, or type in a family favourite."),
        h("div", { class: "head-actions" },
          canRead() ? h("a", { class: "button primary", href: "#/recipes/read" }, "✨ Fill one in with Claude") : null,
          h("a", { class: "button", href: "#/recipes/new" }, "Type one in"))));
      return;
    }
    const q = query.trim().toLowerCase();
    const shown = all
      .filter((r) => !tag || tagsOf(r).some((t) => t.toLowerCase() === tag.toLowerCase()))
      .filter((r) => !q || r.title.toLowerCase().includes(q) || String(r.tags || "").toLowerCase().includes(q) ||
        (r.ingredients || []).some((i) => String(i.name).toLowerCase().includes(q)));
    if (!shown.length) return fill(grid, h("p", { class: "muted" }, "No recipes match."));
    fill(grid, shown.map((r) => h("a", { href: `#/recipe/${r.id}`, class: "card recipe-card" },
      photoOrEmoji(r, "thumb"),
      h("span", { class: "recipe-card-text" },
        h("span", { class: "title" }, r.title),
        h("span", { class: "muted small" },
          [summary(r), tagsOf(r).join(", "), householdName(r.household) && `🏡 ${householdName(r.household)}`]
            .filter(Boolean).join(" · "))))));
  }

  // Live updates would redraw the photos every time; only redraw when the recipes themselves change.
  let lastKey = "";
  const update = () => {
    const key = recipesSorted().map((r) => r.id + r.updated).join("|");
    if (key === lastKey) return;
    lastKey = key;
    renderChips();
    renderGrid();
  };
  update();
  setTimeout(() => search.focus(), 0);
  return { el, update };
}

// ---- One recipe --------------------------------------------------------------------

export function recipePage(id) {
  const el = h("div", { class: "page recipe-page" });
  let unticked = new Set();
  let lastKey = "";

  const update = () => {
    const r = store.recipes.get(id);
    if (!r) {
      fill(el, h("h1", null, "Recipe not found"), h("p", { class: "muted" }, "It may have been deleted."),
        h("a", { href: "#/recipes" }, "Back to recipes"));
      return;
    }
    const key = r.updated;
    if (key === lastKey) return;
    lastKey = key;
    const ingredients = r.ingredients || [];
    const steps = r.steps || [];

    const addButton = h("button", { class: "primary", onclick: () => addToList(r, ingredients.filter((_, i) => !unticked.has(i))) });
    const setAddLabel = () => {
      const n = ingredients.length - unticked.size;
      addButton.textContent = n === ingredients.length ? "Add ingredients to a list" : `Add ${plural(n, "ingredient")} to a list`;
      addButton.disabled = n === 0;
    };
    setAddLabel();

    fill(el,
      h("div", { class: "page-head no-print" },
        h("a", { href: "#/recipes" }, "← Recipes"),
        h("div", { class: "head-actions" },
          h("a", { class: "button", href: `#/recipe/${r.id}/edit` }, "Edit"),
          h("button", { onclick: () => window.print() }, "Print"),
          h("button", { onclick: () => copyText(r) }, "Copy as text"),
          h("a", { class: "button", href: `mailto:?subject=${encodeURIComponent("Recipe: " + r.title)}&body=${encodeURIComponent(recipeText(r))}` }, "Email"),
          h("button", { class: "danger-text", onclick: () => remove(r) }, "Delete"))),
      h("div", { class: "recipe-layout" },
        h("div", { class: "recipe-side" },
          r.photo ? photoOrEmoji(r, "hero") : null,
          h("h1", null, r.photo ? "" : emojiOf(r) + " ", r.title),
          summary(r) ? h("p", { class: "muted" }, summary(r)) : null,
          tagsOf(r).length ? h("p", { class: "muted small" }, tagsOf(r).join(" · ")) : null,
          ingredients.length ? [
            h("h2", null, "Ingredients"),
            h("ul", { class: "ingredients" }, ingredients.map((ing, i) => h("li", null,
              h("label", null,
                h("input", {
                  type: "checkbox", class: "check no-print", checked: !unticked.has(i),
                  onchange: (e) => { if (e.target.checked) unticked.delete(i); else unticked.add(i); setAddLabel(); },
                }),
                h("span", null, ingredientLine(ing)))))),
            h("div", { class: "no-print" }, addButton, h("p", { class: "muted small" }, "Untick what you already have.")),
          ] : null),
        h("div", { class: "recipe-main" },
          steps.length ? [h("h2", null, "Method"), h("ol", { class: "steps" }, steps.map((s) => h("li", null, s)))] : null,
          r.notes ? [h("h2", null, "Notes"), h("p", { class: "pre" }, r.notes)] : null,
          r.source ? h("p", { class: "muted small source" }, "From: ",
            /^https?:\/\//i.test(r.source) ? h("a", { href: r.source, rel: "noopener noreferrer", target: "_blank" }, r.source) : r.source) : null)));
  };
  update();
  return { el, update };
}

async function copyText(r) {
  try {
    await navigator.clipboard.writeText(recipeText(r));
    toast("Copied. Paste it into an email or a message.");
  } catch (_) {
    toast("Your browser didn't allow copying. Use Email or Print instead.");
  }
}

async function remove(r) {
  const shared = r.household ? "It's deleted for everyone in your household too." : "This can't be undone.";
  if (!(await confirmBox(`Delete “${r.title}”?`, shared, "Delete", { danger: true }))) return;
  try {
    await deleteRecipe(r);
    location.hash = "#/recipes";
  } catch (err) {
    toast(errorText(err));
  }
}

export async function addToList(r, ingredients) {
  const lists = allLists().filter((l) => l.type === "grocery" || l.type === "general")
    .sort((a, b) => (a.type === "grocery" ? 0 : 1) - (b.type === "grocery" ? 0 : 1));
  if (!lists.length) return toast("Make a grocery list first, then come back to add these.");
  // The recipe's own household's grocery list, else your default household's, else any.
  const home = defaultHousehold();
  let chosen = (lists.find((l) => l.type === "grocery" && r.household && l.household === r.household) ||
    lists.find((l) => l.type === "grocery" && (l.household || "") === home) || lists[0]).id;
  const ok = await dialog("Add to which list?", (close) => [
    h("div", { class: "choices" }, lists.map((l) => h("label", { class: "choice" },
      h("input", { type: "radio", name: "list", checked: l.id === chosen, onchange: () => { chosen = l.id; } }),
      `${typeEmoji(l.type)}  ${l.name}`, householdName(l.household) ? h("span", { class: "muted" }, ` · 🏡 ${householdName(l.household)}`) : null))),
    h("div", { class: "actions" },
      h("button", { class: "text", onclick: () => close(false) }, "Cancel"),
      h("button", { class: "primary", onclick: () => close(true) }, `Add ${plural(ingredients.length, "item")}`)),
  ]);
  if (!ok) return;
  const list = store.lists.get(chosen);
  try {
    await addRecipeToList(list, r, ingredients);
    toast(`Added ${plural(ingredients.length, "item")} to ${list.name}`, { label: "Open list", run: () => { location.hash = `#/list/${list.id}`; } });
  } catch (err) {
    toast(errorText(err));
  }
}

// ---- The recipe form -----------------------------------------------------------------

/** Splits "2 cups flour, sifted" into an amount and a name, for pasted ingredient lists. */
function splitIngredient(line) {
  const clean = line.replace(/^\s*(?:[-*•·▢□]|\d+[.)])\s+/, "").trim();
  const units = "cups?|c\\.|tablespoons?|tbsps?|tbsp\\.?|tbs|teaspoons?|tsps?|tsp\\.?|grams?|g|kg|kilograms?|ml|millilitres?|milliliters?|" +
    "l|litres?|liters?|oz|ounces?|lbs?|pounds?|pinch(?:es)?|dash(?:es)?|cloves?|cans?|tins?|packages?|pkgs?|sticks?|slices?|bunch(?:es)?|handfuls?|sprigs?|heads?|large|medium|small";
  const m = clean.match(new RegExp(`^((?:[\\d¼½¾⅓⅔⅛⅜⅝⅞]+(?:[\\s./-]+[\\d¼½¾⅓⅔⅛⅜⅝⅞]+)*)\\s*(?:(?:${units})\\b\\.?)?)\\s+(.+)$`, "i"));
  let quantity = m ? m[1].trim() : "";
  let name = m ? m[2].trim() : clean;
  let note = "";
  const comma = name.indexOf(",");
  if (comma > 0) { note = name.slice(comma + 1).trim(); name = name.slice(0, comma).trim(); }
  return { quantity, name, note };
}

export function recipeEditPage(id) {
  const existing = id ? store.recipes.get(id) : null;
  let draft = null;
  if (!id) {
    try { draft = JSON.parse(sessionStorage.getItem(DRAFT_KEY) || "null"); } catch (_) { draft = null; }
    sessionStorage.removeItem(DRAFT_KEY);
  }
  if (id && !existing) {
    return { el: h("div", { class: "page" }, h("h1", null, "Recipe not found"), h("a", { href: "#/recipes" }, "Back to recipes")) };
  }
  const start = existing || draft || {};
  const recipeId = existing ? existing.id : newId();
  const households = myHouseholds();
  let household = defaultHousehold();

  const field = (value, attrs = {}) => h("input", { value: value || "", ...attrs });
  const title = field(start.title, { maxlength: 200, required: true, placeholder: "Grandma's chicken pottage" });
  const icon = field(start.icon, { maxlength: 16, class: "emoji-input", placeholder: DEFAULT_EMOJI });
  const servings = field(start.servings, { maxlength: 60, placeholder: "4" });
  const prep = field(start.prep_time, { maxlength: 60, placeholder: "15 min" });
  const cook = field(start.cook_time, { maxlength: 60, placeholder: "1 hr" });
  const tags = field(start.tags, { maxlength: 500, placeholder: "Dinner, Christmas" });
  const notes = h("textarea", { rows: 4, maxlength: 20000 }, start.notes || "");
  const source = field(start.source, { maxlength: 1000, placeholder: "A web address, a cookbook, Grandma" });

  // Ingredients and steps as rows you can add to, remove and reorder.
  const ingredientRows = h("div", { class: "rows-edit" });
  const stepRows = h("div", { class: "rows-edit" });
  const ingredientRow = (ing = { quantity: "", name: "", note: "" }) => {
    const row = h("div", { class: "ing-row" },
      h("input", { class: "qty", value: ing.quantity, placeholder: "amount", "aria-label": "Amount" }),
      h("input", { class: "name", value: ing.name, placeholder: "ingredient", "aria-label": "Ingredient" }),
      h("input", { class: "note", value: ing.note, placeholder: "note", "aria-label": "Note" }),
      rowButtons(() => row));
    return row;
  };
  const stepRow = (text = "") => {
    const row = h("div", { class: "step-row" },
      h("span", { class: "step-no" }),
      h("textarea", { rows: 2, placeholder: "What to do", "aria-label": "Step" }, text),
      rowButtons(() => row));
    return row;
  };
  function rowButtons(getRow) {
    return h("span", { class: "row-buttons" },
      h("button", { type: "button", class: "icon-button", title: "Move up", "aria-label": "Move up", onclick: () => {
        const row = getRow();
        if (row.previousElementSibling) row.parentNode.insertBefore(row, row.previousElementSibling);
        numberSteps();
      } }, "↑"),
      h("button", { type: "button", class: "icon-button", title: "Remove", "aria-label": "Remove", onclick: () => {
        getRow().remove();
        numberSteps();
      } }, "✕"));
  }
  const numberSteps = () => [...stepRows.children].forEach((row, i) => { row.querySelector(".step-no").textContent = `${i + 1}.`; });
  (start.ingredients && start.ingredients.length ? start.ingredients : [undefined]).forEach((i) => ingredientRows.appendChild(ingredientRow(i)));
  (start.steps && start.steps.length ? start.steps : [""]).forEach((s) => stepRows.appendChild(stepRow(s)));
  numberSteps();

  const pasteIngredients = async () => {
    const box = h("textarea", { rows: 10, placeholder: "2 cups flour\n1 tsp salt\n3 eggs, beaten" });
    const text = await dialog("Paste ingredients", (close) => [
      h("p", { class: "muted small" }, "One ingredient per line. Amounts are split off where they can be."),
      box,
      h("div", { class: "actions" },
        h("button", { class: "text", onclick: () => close(null) }, "Cancel"),
        h("button", { class: "primary", onclick: () => close(box.value) }, "Add them"))]);
    if (!text) return;
    // Replace the one empty starter row, if that's all there is.
    const only = [...ingredientRows.children];
    if (only.length === 1 && !only[0].querySelector(".name").value) only[0].remove();
    text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean).forEach((l) => ingredientRows.appendChild(ingredientRow(splitIngredient(l))));
  };
  const pasteSteps = async () => {
    const box = h("textarea", { rows: 10, placeholder: "Heat the oven to 350°F.\n\nMix the flour and salt…" });
    const text = await dialog("Paste the method", (close) => [
      h("p", { class: "muted small" }, "Each line (or paragraph) becomes a step. Step numbers are taken off."),
      box,
      h("div", { class: "actions" },
        h("button", { class: "text", onclick: () => close(null) }, "Cancel"),
        h("button", { class: "primary", onclick: () => close(box.value) }, "Add them"))]);
    if (!text) return;
    const only = [...stepRows.children];
    if (only.length === 1 && !only[0].querySelector("textarea").value) only[0].remove();
    const parts = /\n\s*\n/.test(text) ? text.split(/\n\s*\n/) : text.split(/\r?\n/);
    parts.map((p) => p.replace(/\s+/g, " ").replace(/^\s*(?:step\s*)?\d+[.):]\s*/i, "").trim()).filter(Boolean)
      .forEach((p) => stepRows.appendChild(stepRow(p)));
    numberSteps();
  };

  // The photo: a file you pick or drop, the web page's photo (from Claude's reading), or the one it has.
  let pickedFile = null;
  let removePhoto = false;
  let useWebPhoto = !!(draft && draft.imageUrl);
  const photoBox = h("div", { class: "photo-box" });
  const fileInput = h("input", { type: "file", accept: "image/*", hidden: true, onchange: () => {
    if (fileInput.files[0]) { pickedFile = fileInput.files[0]; removePhoto = false; useWebPhoto = false; renderPhoto(); }
  } });
  function renderPhoto() {
    let preview = null;
    if (pickedFile) preview = h("img", { src: previewUrl(pickedFile), alt: "New photo" });
    else if (useWebPhoto) {
      preview = h("img", { src: draft.imageUrl, alt: "The web page's photo", referrerpolicy: "no-referrer" });
      // Some sites don't let other pages show their pictures; the server can usually still fetch it on save.
      preview.addEventListener("error", () => preview.replaceWith(h("p", { class: "muted" }, "🖼️ The web page's photo")), { once: true });
    }
    else if (existing && existing.photo && !removePhoto) preview = photoOrEmoji(existing, "preview");
    const has = !!preview;
    fill(photoBox,
      preview,
      useWebPhoto && !pickedFile ? h("p", { class: "muted small" }, "The web page's own photo. It's saved with the recipe.") : null,
      h("div", { class: "head-actions" },
        h("button", { type: "button", onclick: () => fileInput.click() }, has ? "Change photo" : "Add photo"),
        has ? h("button", { type: "button", class: "text", onclick: () => {
          pickedFile = null; useWebPhoto = false; removePhoto = !!(existing && existing.photo); renderPhoto();
        } }, "Remove photo") : null),
      h("p", { class: "muted small" }, "Or drop a picture here."),
      fileInput);
  }
  photoBox.addEventListener("dragover", (e) => { e.preventDefault(); photoBox.classList.add("over"); });
  photoBox.addEventListener("dragleave", () => photoBox.classList.remove("over"));
  photoBox.addEventListener("drop", (e) => {
    e.preventDefault();
    photoBox.classList.remove("over");
    const file = [...(e.dataTransfer?.files || [])].find((f) => f.type.startsWith("image/"));
    if (file) { pickedFile = file; removePhoto = false; useWebPhoto = false; renderPhoto(); }
  });
  renderPhoto();

  const status = h("p", { class: "error", role: "alert" });
  const saveButton = h("button", { type: "submit", class: "primary big" }, "Save recipe");

  const form = h("form", {
    class: "recipe-form",
    onsubmit: async (e) => {
      e.preventDefault();
      if (!title.value.trim()) { status.textContent = "Give the recipe a name."; return title.focus(); }
      saveButton.disabled = true;
      status.textContent = "";
      const fields = {
        title: title.value, icon: icon.value, servings: servings.value, prep_time: prep.value, cook_time: cook.value,
        tags: tags.value, notes: notes.value, source: source.value,
        ingredients: [...ingredientRows.children].map((row) => ({
          quantity: row.querySelector(".qty").value, name: row.querySelector(".name").value, note: row.querySelector(".note").value,
        })),
        steps: [...stepRows.children].map((row) => row.querySelector("textarea").value),
      };
      try {
        await saveRecipe(recipeId, fields, household);
      } catch (err) {
        status.textContent = errorText(err);
        saveButton.disabled = false;
        return;
      }
      // The recipe is saved; a photo that doesn't go up is reported but doesn't lose the recipe.
      try {
        if (pickedFile) await setRecipePhoto(recipeId, await recipePhoto(pickedFile));
        else if (useWebPhoto) await setRecipePhotoFromUrl(recipeId, draft.imageUrl);
        else if (removePhoto) await removeRecipePhoto(recipeId);
      } catch (err) {
        toast("The recipe is saved, but the photo couldn't be: " + errorText(err));
      }
      location.hash = `#/recipe/${recipeId}`;
    },
  },
  draft ? h("p", { class: "callout" }, "✨ Claude filled this in. Check it against the recipe, fix anything it got wrong, then save.") : null,
  h("div", { class: "form-grid" },
    h("div", { class: "form-col" },
      h("div", { class: "two" }, h("label", { class: "emoji-label" }, "Emoji", icon), h("label", { class: "grow" }, "Name", title)),
      !existing && households.length ? [
        h("p", { class: "label" }, "Keep for"),
        h("div", { class: "choices row" }, [["", "Just me"], ...households.map((x) => [x.id, `🏡 ${x.name}`])].map(([v, label]) =>
          h("label", { class: "choice" }, h("input", { type: "radio", name: "household", checked: v === household, onchange: () => { household = v; } }), label))),
      ] : null,
      h("div", { class: "three" }, h("label", null, "Serves", servings), h("label", null, "Prep", prep), h("label", null, "Cook", cook)),
      h("label", null, "Tags", tags, h("span", { class: "hint" }, "Separate tags with commas")),
      h("p", { class: "label" }, "Photo"),
      photoBox,
      h("label", null, "Notes", notes),
      h("label", null, "Where it's from", source)),
    h("div", { class: "form-col" },
      h("div", { class: "label-row" }, h("p", { class: "label" }, "Ingredients"),
        h("button", { type: "button", class: "text", onclick: pasteIngredients }, "Paste a list…")),
      ingredientRows,
      h("button", { type: "button", class: "text", onclick: () => ingredientRows.appendChild(ingredientRow()).querySelector(".qty").focus() }, "+ Add ingredient"),
      h("div", { class: "label-row" }, h("p", { class: "label" }, "Method"),
        h("button", { type: "button", class: "text", onclick: pasteSteps }, "Paste steps…")),
      stepRows,
      h("button", { type: "button", class: "text", onclick: () => { stepRows.appendChild(stepRow()).querySelector("textarea").focus(); numberSteps(); } }, "+ Add step"))),
  status,
  h("div", { class: "actions sticky" },
    h("button", { type: "button", class: "text", onclick: async () => {
      if (await confirmBox(existing ? "Discard your changes?" : "Discard this recipe?", "", "Discard")) {
        location.hash = existing ? `#/recipe/${existing.id}` : "#/recipes";
      }
    } }, "Cancel"),
    saveButton));

  const el = h("div", { class: "page" },
    h("div", { class: "page-head" }, h("h1", null, existing ? "Edit recipe" : draft ? "Check the recipe" : "New recipe")),
    form);
  setTimeout(() => (draft || existing ? null : title.focus()), 0);
  return { el };
}

// ---- Fill in with Claude -----------------------------------------------------------

export function recipeReadPage() {
  const el = h("div", { class: "page narrow" });
  if (!canRead()) {
    fill(el, h("h1", null, "Fill in with Claude"),
      h("p", null, "Reading recipes with Claude needs your Larder server to have an Anthropic API key and a recent update. Ask whoever runs your server."),
      h("a", { href: "#/recipes" }, "Back to recipes"));
    return { el };
  }
  const pages = []; // picture files, in page order
  const url = h("input", { type: "url", placeholder: "https://…", "aria-label": "Recipe web address" });
  const text = h("textarea", { rows: 8, placeholder: "Paste the recipe here: the ingredients and the method." });
  const pageList = h("div", { class: "pages" });
  const pickPages = h("input", { type: "file", accept: "image/*", multiple: true, hidden: true, onchange: () => addPages(pickPages.files) });
  const pickPdf = h("input", { type: "file", accept: "application/pdf", hidden: true, onchange: () => pickPdf.files[0] && readPdf(pickPdf.files[0]) });
  const error = h("p", { class: "error", role: "alert" });
  const choose = h("div");
  const busy = h("div", { class: "loading", hidden: true },
    h("div", { class: "spinner" }),
    h("p", null, "Claude is reading the recipe…"),
    h("p", { class: "muted small" }, "This can take a minute, longer for several pages."));
  const results = h("div", { hidden: true });

  function addPages(files) {
    for (const f of files) if (f.type.startsWith("image/") && pages.length < MAX_PAGES) pages.push(f);
    pickPages.value = "";
    renderPages();
  }
  function renderPages() {
    fill(pageList,
      pages.map((f, i) => h("figure", { class: "page-thumb" },
        h("img", { src: previewUrl(f), alt: `Page ${i + 1}` }),
        h("figcaption", null, `Page ${i + 1}`),
        h("span", { class: "row-buttons" },
          i > 0 ? h("button", { type: "button", class: "icon-button", title: "Move earlier", "aria-label": `Move page ${i + 1} earlier`,
            onclick: () => { [pages[i - 1], pages[i]] = [pages[i], pages[i - 1]]; renderPages(); } }, "←") : null,
          h("button", { type: "button", class: "icon-button", title: "Remove", "aria-label": `Remove page ${i + 1}`,
            onclick: () => { pages.splice(i, 1); renderPages(); } }, "✕")))),
      pages.length < MAX_PAGES ? h("button", { type: "button", class: "page-add", onclick: () => pickPages.click() },
        pages.length ? "+ Next page" : "+ Choose page photos") : null);
    readPagesButton.hidden = !pages.length;
    readPagesButton.textContent = pages.length === 1 ? "Read this page" : `Read these ${pages.length} pages`;
  }
  const readPagesButton = h("button", { class: "primary", hidden: true, onclick: async () => {
    const files = [...pages];
    read(async () => readRecipe({ images: await Promise.all(files.map(pageForReading)) }));
  } });

  async function read(getReply) {
    error.textContent = "";
    choose.hidden = true;
    busy.hidden = false;
    try {
      const reply = await getReply();
      const found = (reply.recipes || []).filter((r) => r && (r.title || (r.ingredients || []).length));
      busy.hidden = true;
      if (!found.length) {
        choose.hidden = false;
        error.textContent = "Claude didn't find a recipe in that. Check it's the right page, or try clearer photos.";
        return;
      }
      if (found.length === 1) return openDraft(found[0], reply.imageUrl);
      results.hidden = false;
      fill(results,
        h("h2", null, `Claude found ${found.length} recipes`),
        h("p", { class: "muted" }, "Pick one to check and save. You can come back for the others."),
        h("div", { class: "cards" }, found.map((r, i) => h("button", { class: "card list-card", onclick: () => openDraft(r, i === 0 ? reply.imageUrl : "") },
          h("span", { class: "badge" }, r.emoji || DEFAULT_EMOJI),
          h("span", { class: "grow" },
            h("span", { class: "title" }, r.title || "Untitled recipe"),
            h("span", { class: "muted small" }, `${plural((r.ingredients || []).length, "ingredient")} · ${plural((r.steps || []).length, "step")}`))))),
        h("button", { class: "text", onclick: () => { results.hidden = true; choose.hidden = false; } }, "Read something else"));
    } catch (err) {
      busy.hidden = true;
      choose.hidden = false;
      error.textContent = errorText(err);
    }
  }

  function openDraft(r, imageUrl) {
    sessionStorage.setItem(DRAFT_KEY, JSON.stringify({
      title: r.title || "", icon: r.emoji || "", servings: r.servings || "", prep_time: r.prep_time || "", cook_time: r.cook_time || "",
      ingredients: (r.ingredients || []).map((i) => ({ quantity: i.quantity || "", name: i.name || "", note: i.note || "" })).filter((i) => i.name),
      steps: (r.steps || []).filter(Boolean), notes: r.notes || "", source: r.source || "",
      tags: Array.isArray(r.tags) ? r.tags.join(", ") : r.tags || "",
      imageUrl: /^https:\/\//i.test(imageUrl || "") ? imageUrl : "",
    }));
    location.hash = "#/recipes/new";
  }

  async function readPdf(file) {
    pickPdf.value = "";
    if (file.size > MAX_PDF_BYTES) { error.textContent = "That PDF is too big (over 7 MB). Try one with just the recipe."; return; }
    read(async () => readRecipe({ pdf: await blobToBase64(file) }));
  }

  const readUrl = () => {
    let address = url.value.trim();
    if (!address) { error.textContent = "Paste the recipe's web address."; return url.focus(); }
    if (!/^https?:\/\//i.test(address)) address = "https://" + address;
    read(() => readRecipe({ url: address }));
  };

  // Drop zone for page photos and PDFs anywhere on the page.
  el.addEventListener("dragover", (e) => { e.preventDefault(); el.classList.add("over"); });
  el.addEventListener("dragleave", (e) => { if (e.target === el) el.classList.remove("over"); });
  el.addEventListener("drop", (e) => {
    e.preventDefault();
    el.classList.remove("over");
    const files = [...(e.dataTransfer?.files || [])];
    const pdf = files.find((f) => f.type === "application/pdf");
    if (pdf) return readPdf(pdf);
    addPages(files);
  });
  // Pasting a picture (a screenshot) adds it as a page; pasting an address fills in the address box.
  const onPaste = (e) => {
    const files = [...(e.clipboardData?.files || [])].filter((f) => f.type.startsWith("image/"));
    if (files.length) { e.preventDefault(); addPages(files); }
  };
  document.addEventListener("paste", onPaste);

  fill(choose,
    h("p", { class: "muted" }, "Claude reads the recipe and fills in the recipe form. You check it, add a photo if you like, and save."),
    error,
    h("section", { class: "card read-card" },
      h("h2", null, "🌐 From a web page"),
      h("form", { class: "two", onsubmit: (e) => { e.preventDefault(); readUrl(); } }, url, h("button", { class: "primary", type: "submit" }, "Read the page"))),
    h("section", { class: "card read-card" },
      h("h2", null, "📷 From a book"),
      h("p", { class: "muted small" }, `Photos of each page, in order: a recipe can run over several pages (up to ${MAX_PAGES}). Drop them here, choose them, or paste a screenshot.`),
      pageList, pickPages, readPagesButton),
    h("section", { class: "card read-card" },
      h("h2", null, "📄 From a PDF"),
      h("button", { onclick: () => pickPdf.click() }, "Choose a PDF"), pickPdf,
      h("span", { class: "muted small" }, " or drop one here")),
    h("section", { class: "card read-card" },
      h("h2", null, "📋 From text"),
      text,
      h("button", { class: "primary", onclick: () => text.value.trim() ? read(() => readRecipe({ text: text.value })) : text.focus() }, "Read the text")),
    h("p", { class: "muted small" }, "What you choose is sent through your Larder server to Anthropic's Claude to be read."));

  fill(el,
    h("div", { class: "page-head" }, h("h1", null, "✨ Fill in with Claude"), h("a", { href: "#/recipes" }, "Cancel")),
    choose, busy, results);
  renderPages();
  setTimeout(() => url.focus(), 0);
  return { el, destroy: () => document.removeEventListener("paste", onPaste) };
}
