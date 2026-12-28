/// <reference path="../pb_data/types.d.ts" />

// Recipe import: turns a recipe PDF or pasted recipe text into one combined shopping list, using
// Anthropic's Claude API. Turned on by setting ANTHROPIC_API_KEY for the container (see server/README.md).
//
// Each handler runs in its own JS context, so everything it needs is defined inside it.

// Lets the app know whether to show "Import recipe…".
routerAdd("GET", "/api/larder/features", (e) => {
  const flyers = require(`${__hooks}/flyers_lib.js`).settings();
  return e.json(200, {
    recipeImport: !!$os.getenv("ANTHROPIC_API_KEY"),
    // Saved recipes (the recipes collection). Older servers don't say this, and the app then keeps
    // its recipes on the phone until the server is updated.
    recipes: true,
    // Reading a recipe from a web page, photos, a PDF or text into the recipe form (recipe_read.pb.js).
    recipeRead: !!$os.getenv("ANTHROPIC_API_KEY"),
    // Meal ideas from what's in your pantry and freezer (meal_ideas.pb.js).
    mealIdeas: !!$os.getenv("ANTHROPIC_API_KEY"),
    flyers: flyers.on,
    // Who runs this server, for the web app's sign-in page (the same as the old front page showed).
    contact: ($os.getenv("LARDER_CONTACT") || "").trim().replace(/[^A-Za-z0-9.@+_-]/g, ""),
    // What households get unless they choose their own; only for signed-in users, since this
    // address can be read without signing in.
    flyersDefaultPostal: e.auth ? flyers.defaultPostal : "",
    flyersDefaultStores: e.auth ? flyers.defaultStores : "",
  });
});

// Body: { "pdf": "<base64>" } or { "text": "..." }, plus "aisles": ["Produce", ...] to file items under.
// Reply: { "items": [ { name, quantity, recipes, aisle, emoji, staple, optional, note } ] }
routerAdd("POST", "/api/larder/import-recipe", (e) => {
  const apiKey = $os.getenv("ANTHROPIC_API_KEY");
  if (!apiKey) {
    return e.json(503, { message: "Recipe import isn't set up on this server." });
  }
  // Only accounts the server's owner has verified may spend the API budget.
  if (!e.auth || !e.auth.verified()) {
    return e.json(403, { message: "Only verified accounts can import recipes. Ask whoever runs your server to verify you." });
  }

  const body = e.requestInfo().body || {};
  const pdf = typeof body.pdf === "string" ? body.pdf : "";
  const text = typeof body.text === "string" ? body.text : "";
  const aisles = Array.isArray(body.aisles) ? body.aisles.map((a) => String(a)).slice(0, 60) : [];
  if (!pdf && !text.trim()) {
    return e.json(400, { message: "Send a PDF or some recipe text." });
  }
  if (text.length > 200000) {
    return e.json(400, { message: "That's too much text for one import. Try one or a few recipes at a time." });
  }

  const instructions = [
    "Make one combined grocery shopping list for everything in these recipes.",
    "Reply only by calling the shopping_list tool once, with every item. Don't write anything else.",
    "",
    "Rules:",
    "- One item per thing to buy. Merge the same ingredient across all the recipes into a single item.",
    "- Split lines that name several ingredients. \"2 carrots and 1 parsnip\" is two items; \"Crust: flour, salt, lard\" is three.",
    "- When a line offers alternatives (\"butter or lard\"), use the first one as the item and put the others in note, like \"or lard\".",
    "- Add up the quantities of each item across recipes. Convert to one sensible unit when the units are compatible",
    "  (tsp/tbsp/cup, g/kg, ml/l, counts). If some can't be combined (\"1 tsp\" and \"a pinch\"), give the total of what can be",
    "  added and append the rest, like \"1 1/2 tsp + a pinch\". Keep the recipe's measuring system (metric if it uses metric).",
    "- Leave out water, and things that come from another recipe in the same document (like a sauce made earlier).",
    "- staple: true only for basics nearly every kitchen already has: salt, black pepper, cooking oil, white sugar.",
    "- optional: true when the recipe says the ingredient is optional.",
    "- name: what you'd write on a shopping list, in sentence case (\"Carrots\", \"Ground ginger\", \"Bone-in leg of lamb\").",
    "- recipes: the short names of the recipes that use the item.",
    "- emoji: one emoji that fits the item.",
    aisles.length
      ? "- aisle: the best match from exactly these aisle names, or an empty string if none fits: " + aisles.map((a) => "\"" + a + "\"").join(", ")
      : "- aisle: an empty string.",
  ].join("\n");

  const tool = {
    name: "shopping_list",
    description: "The combined shopping list for the recipes.",
    input_schema: {
      type: "object",
      properties: {
        items: {
          type: "array",
          items: {
            type: "object",
            properties: {
              name: { type: "string" },
              quantity: { type: "string", description: "Total amount to buy, or empty if unknown." },
              recipes: { type: "array", items: { type: "string" } },
              aisle: { type: "string" },
              emoji: { type: "string" },
              staple: { type: "boolean" },
              optional: { type: "boolean" },
              note: { type: "string", description: "Alternatives or buying hints, or empty." },
            },
            required: ["name", "quantity", "recipes", "aisle", "emoji", "staple", "optional", "note"],
          },
        },
      },
      required: ["items"],
    },
  };

  const content = [];
  if (pdf) {
    content.push({ type: "document", source: { type: "base64", media_type: "application/pdf", data: pdf } });
  } else {
    content.push({ type: "text", text: "<recipes>\n" + text + "\n</recipes>" });
  }
  content.push({ type: "text", text: instructions });

  const model = $os.getenv("LARDER_AI_MODEL") || "claude-sonnet-5-5";
  // Room for the model's thinking as well as the list itself. A whole menu needs well over 8000.
  const maxTokens = parseInt($os.getenv("LARDER_AI_MAX_TOKENS") || "", 10) || 20000;
  let res;
  try {
    res = $http.send({
      url: "https://api.anthropic.com/v1/messages",
      method: "POST",
      // Just under the app's own 240 s wait, so the app hears about a timeout rather than giving up first.
      timeout: 220,
      headers: {
        "content-type": "application/json",
        "x-api-key": apiKey,
        "anthropic-version": "2023-06-01",
      },
      body: JSON.stringify({
        model: model,
        max_tokens: maxTokens,
        system: "You turn recipes into a combined grocery shopping list for a family's shared shopping-list app. " +
          "You always answer by calling the shopping_list tool.",
        tools: [tool],
        // Some models don't allow forcing a particular tool, so let the model choose; the
        // instructions tell it to use the tool, and a plain-JSON answer is accepted below too.
        tool_choice: { type: "auto" },
        messages: [{ role: "user", content: content }],
      }),
    });
  } catch (err) {
    return e.json(502, { message: "Couldn't reach the AI service: " + err });
  }

  const reply = res.json || {};
  if (res.statusCode !== 200) {
    const detail = reply.error && reply.error.message ? reply.error.message : "no details";
    e.app.logger().error("Recipe import failed", "status", res.statusCode, "detail", detail);
    return e.json(502, { message: "The AI service replied " + res.statusCode + ": " + detail });
  }

  const blocks = reply.content || [];

  // Pull an items array out of whatever shape the answer came back in.
  const asItems = (value) => {
    if (Array.isArray(value)) return value;
    if (value && Array.isArray(value.items)) return value.items;
    if (value && typeof value.items === "string") {
      try { return asItems(JSON.parse(value.items)); } catch (_) {}
    }
    return null;
  };

  let items = null;
  // 1. The shopping_list tool call (the normal case).
  for (const block of blocks) {
    if (block.type === "tool_use") {
      items = asItems(block.input);
      if (items !== null) break;
    }
  }
  // 2. A JSON answer written as text, possibly inside a ```json code fence.
  if (items === null) {
    for (const block of blocks) {
      if (block.type !== "text" || !block.text) continue;
      const text = block.text.replace(/```(?:json)?/g, "");
      const candidates = [[text.indexOf("{"), text.lastIndexOf("}")], [text.indexOf("["), text.lastIndexOf("]")]];
      for (const [a, b] of candidates) {
        if (a < 0 || b <= a) continue;
        try {
          items = asItems(JSON.parse(text.substring(a, b + 1)));
        } catch (_) {}
        if (items !== null) break;
      }
      if (items !== null) break;
    }
  }

  if (items === null && reply.stop_reason === "max_tokens") {
    return e.json(502, {
      message: "The recipe was too long for one answer (the AI ran out of room). Try importing fewer recipes at a time, " +
        "or raise LARDER_AI_MAX_TOKENS in the server's .env.",
    });
  }
  if (items === null) {
    const types = blocks.map((b) => b.type).join(", ") || "none";
    let snippet = "";
    for (const block of blocks) {
      if (block.type === "text" && block.text) { snippet = block.text.substring(0, 300); break; }
    }
    e.app.logger().error("Recipe import: no list in reply", "stop_reason", reply.stop_reason, "blocks", types,
      "text", snippet, "raw", JSON.stringify(reply).substring(0, 3000));
    return e.json(502, {
      message: "The AI service didn't return a shopping list (stop reason: " + reply.stop_reason +
        "; reply parts: " + types + ")" + (snippet ? ". It said: " + snippet : "."),
    });
  }

  e.app.logger().info("Recipe import", "user", e.auth.id, "items", items.length,
    "input_tokens", reply.usage ? reply.usage.input_tokens : 0, "output_tokens", reply.usage ? reply.usage.output_tokens : 0);
  return e.json(200, { items: items, model: model });
}, $apis.requireAuth("users"));
