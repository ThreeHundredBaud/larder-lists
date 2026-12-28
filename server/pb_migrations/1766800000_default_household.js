/// <reference path="../pb_data/types.d.ts" />

// Each person's default household: where new lists and recipes go, which grocery list a recipe's
// ingredients go to, and whose store fliers show. Kept on the user record so phones, tablets and the
// web app agree. Blank (or a household they've left) means their oldest household.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users");
  const households = app.findCollectionByNameOrId("households");
  users.fields.add(new RelationField({ name: "default_household", collectionId: households.id, maxSelect: 1, cascadeDelete: false }));
  app.save(users);
}, (app) => {
  const users = app.findCollectionByNameOrId("users");
  users.fields.removeByName("default_household");
  app.save(users);
});
