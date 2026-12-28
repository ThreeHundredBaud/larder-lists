/// <reference path="../pb_data/types.d.ts" />

// Recipes: kept for a household (or for yourself), with ingredients, steps and an optional photo.
// Ingredients are [{ name, quantity, note }] and steps are ["…", "…"], both stored as JSON.
// The photo is a protected file: the app asks for a short-lived file token to download it.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users");
  const households = app.findCollectionByNameOrId("households");

  const recipes = new Collection({
    type: "base",
    name: "recipes",
    fields: [
      { name: "household", type: "relation", collectionId: households.id, maxSelect: 1, cascadeDelete: true },
      { name: "owner", type: "relation", collectionId: users.id, maxSelect: 1, cascadeDelete: true, required: true },
      { name: "title", type: "text", required: true, max: 200 },
      { name: "icon", type: "text", max: 32 },
      { name: "servings", type: "text", max: 60 },
      { name: "prep_time", type: "text", max: 60 },
      { name: "cook_time", type: "text", max: 60 },
      { name: "ingredients", type: "json", maxSize: 200000 },
      { name: "steps", type: "json", maxSize: 400000 },
      { name: "notes", type: "text", max: 20000 },
      { name: "source", type: "text", max: 1000 },
      { name: "tags", type: "text", max: 500 },
      {
        name: "photo", type: "file", maxSelect: 1, maxSize: 10 * 1024 * 1024, protected: true,
        mimeTypes: ["image/jpeg", "image/png", "image/webp"], thumbs: ["1200x0"],
      },
      { name: "created", type: "autodate", onCreate: true, onUpdate: false },
      { name: "updated", type: "autodate", onCreate: true, onUpdate: true },
    ],
    indexes: ["CREATE INDEX idx_recipes_household ON recipes (household)"],
  });
  app.save(recipes);

  const scopeAccess =
    "(owner = @request.auth.id || (household != '' && household.household_members_via_household.user ?= @request.auth.id))";
  recipes.listRule = scopeAccess;
  recipes.viewRule = scopeAccess;
  recipes.createRule =
    "@request.auth.id != '' && @request.body.owner = @request.auth.id && " +
    "(household = '' || household.household_members_via_household.user ?= @request.auth.id)";
  recipes.updateRule = scopeAccess + " && @request.body.household:isset = false && @request.body.owner:isset = false";
  recipes.deleteRule = scopeAccess;
  app.save(recipes);
}, (app) => {
  app.delete(app.findCollectionByNameOrId("recipes"));
});
