/// <reference path="../pb_data/types.d.ts" />

// Deleting an account (from the app, or the /delete-account web page), the /privacy page, and a
// small front page at / linking to them.

// Deletes the signed-in user's account, after checking their password. Shared things survive:
// a household they own passes to its longest-standing other member (or is deleted if nobody else
// is in it), and their lists, aisles, item memory, products and recipes in households that carry on pass to
// that household's owner. Everything else of theirs goes with the account.
routerAdd("POST", "/api/larder/delete-account", (e) => {
  const body = e.requestInfo().body || {};
  const password = String(body["password"] || "");
  const user = $app.findRecordById("users", e.auth.id);
  if (!password || !user.validatePassword(password)) {
    return e.json(400, { message: "That password isn't right." });
  }

  const summary = { householdsPassedOn: [], householdsDeleted: [] };
  $app.runInTransaction((tx) => {
    // Households they own: pass each on, or let it go with the account.
    const owned = tx.findRecordsByFilter("households", "owner = {:u}", "", 0, 0, { u: user.id });
    for (const h of owned) {
      let next = null;
      try {
        next = tx.findRecordsByFilter(
          "household_members", "household = {:h} && user != {:u}", "created", 1, 0, { h: h.id, u: user.id })[0] || null;
      } catch (_) {}
      if (!next) {
        summary.householdsDeleted.push(h.getString("name"));
        continue; // deleted below along with the account (and with it, its lists and aisles)
      }
      h.set("owner", next.getString("user"));
      tx.save(h);
      next.set("role", "owner");
      tx.save(next);
      summary.householdsPassedOn.push(h.getString("name"));
    }

    // In every household that carries on, what this user created passes to the household's owner.
    const memberships = tx.findRecordsByFilter("household_members", "user = {:u}", "", 0, 0, { u: user.id });
    for (const m of memberships) {
      const h = tx.findRecordById("households", m.getString("household"));
      const owner = h.getString("owner");
      if (owner === user.id) continue; // nobody else in it: it goes
      for (const collection of ["lists", "categories", "item_memory", "products", "recipes"]) {
        let records = [];
        try {
          records = tx.findRecordsByFilter(collection, "household = {:h} && owner = {:u}", "", 0, 0, { h: h.id, u: user.id });
        } catch (_) {}
        for (const r of records) {
          r.set("owner", owner);
          tx.save(r);
        }
      }
    }

    // The account itself. Its personal lists, aisles, memory, memberships, shares and invites go
    // with it (the database deletes everything that belongs only to it).
    tx.delete(user);
  });

  $app.logger().info("Account deleted", "households passed on", summary.householdsPassedOn.length,
    "households deleted", summary.householdsDeleted.length);
  return e.json(200, summary);
}, $apis.requireAuth("users"));

// The pages are in pb_hooks/pages, with {{SERVER}} and {{CONTACT}} (LARDER_CONTACT) filled in.
// (Each handler runs on its own, so the filling-in is written out in both.)
routerAdd("GET", "/delete-account", (e) => {
  const contact = ($os.getenv("LARDER_CONTACT") || "").trim().replace(/[^A-Za-z0-9.@+_-]/g, "");
  // Only letters, digits, dots, dashes and a port: the address comes from the request.
  const host = String(e.request.host || "").replace(/[^A-Za-z0-9.:-]/g, "") || "this server";
  const text = toString($os.readFile(`${__hooks}/pages/delete-account.html`));
  return e.html(200, text.split("{{SERVER}}").join(host)
    .split("{{CONTACT}}").join(contact ? `<a href="mailto:${contact}">${contact}</a>` : "the person who runs this server"));
});

routerAdd("GET", "/privacy", (e) => {
  const contact = ($os.getenv("LARDER_CONTACT") || "").trim().replace(/[^A-Za-z0-9.@+_-]/g, "");
  // Only letters, digits, dots, dashes and a port: the address comes from the request.
  const host = String(e.request.host || "").replace(/[^A-Za-z0-9.:-]/g, "") || "this server";
  const text = toString($os.readFile(`${__hooks}/pages/privacy.html`));
  return e.html(200, text.split("{{SERVER}}").join(host)
    .split("{{CONTACT}}").join(contact ? `<a href="mailto:${contact}">${contact}</a>` : "the person who runs this server"));
});

routerAdd("GET", "/{$}", (e) => {
  const contact = ($os.getenv("LARDER_CONTACT") || "").trim().replace(/[^A-Za-z0-9.@+_-]/g, "");
  // Only letters, digits, dots, dashes and a port: the address comes from the request.
  const host = String(e.request.host || "").replace(/[^A-Za-z0-9.:-]/g, "") || "this server";
  const text = toString($os.readFile(`${__hooks}/pages/index.html`));
  return e.html(200, text.split("{{SERVER}}").join(host)
    .split("{{CONTACT}}").join(contact ? `<a href="mailto:${contact}">${contact}</a>` : "the person who runs this server"));
});
