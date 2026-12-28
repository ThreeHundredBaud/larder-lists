/// <reference path="../pb_data/types.d.ts" />

// How many come in one package of a product (18 for a carton of 18 eggs), so scanning it into an
// inventory or putting it away counts them all. 0 or blank means one.
migrate((app) => {
  const products = app.findCollectionByNameOrId("products");
  products.fields.add(new NumberField({ name: "pack_size", min: 0, max: 1000, onlyInt: true }));
  app.save(products);
}, (app) => {
  const products = app.findCollectionByNameOrId("products");
  products.fields.removeByName("pack_size");
  app.save(products);
});
