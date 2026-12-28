/// <reference path="../pb_data/types.d.ts" />

// Support for the web app (pb_public, served at "/").
//
// Each handler runs in its own JS context, so everything it needs is defined inside it.

// The web app's files change when the server is updated: make browsers check for a new copy each
// time rather than keeping an old one. (They still reuse it when it hasn't changed.)
routerUse((e) => {
  const path = e.request.url.path || "";
  if (!path.startsWith("/api/") && !path.startsWith("/_/")) {
    e.response.header().set("Cache-Control", "no-cache");
  }
  return e.next();
});

// Body: { "recipe": "<id>", "url": "https://…/photo.jpg" }. The server downloads the picture (a
// recipe web page's own photo) and makes it the recipe's photo. Used by the web app, which can't
// download pictures from other sites itself.
routerAdd("POST", "/api/larder/recipe-photo-from-url", (e) => {
  const body = e.requestInfo().body || {};
  const recipeId = typeof body.recipe === "string" ? body.recipe : "";
  const url = typeof body.url === "string" ? body.url.trim() : "";

  const m = url.match(/^https:\/\/([^/?#:]+)(?::\d+)?(?:[/?#]|$)/i);
  if (!recipeId || !m) return e.json(400, { message: "Send a recipe and a picture's https:// address." });

  const h = m[1].toLowerCase();
  const v4 = h.match(/^(\d+)\.(\d+)\.(\d+)\.(\d+)$/);
  const privateHost = h === "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") ||
    h.endsWith(".internal") || h.endsWith(".home") || h.indexOf(".") < 0 ||
    (v4 && (+v4[1] === 10 || +v4[1] === 127 || +v4[1] === 0 || (+v4[1] === 169 && +v4[2] === 254) ||
      (+v4[1] === 172 && +v4[2] >= 16 && +v4[2] <= 31) || (+v4[1] === 192 && +v4[2] === 168) ||
      (+v4[1] === 100 && +v4[2] >= 64 && +v4[2] <= 127)));
  if (privateHost) return e.json(400, { message: "Only pictures on public web sites can be used." });

  let record;
  try {
    record = e.app.findRecordById("recipes", recipeId);
  } catch (_) {
    return e.json(404, { message: "That recipe wasn't found." });
  }
  // The same check as editing the recipe yourself.
  if (!e.app.canAccessRecord(record, e.requestInfo(), record.collection().updateRule)) {
    return e.json(403, { message: "You can't change that recipe." });
  }

  let res;
  try {
    res = $http.send({ url: url, method: "GET", timeout: 30, headers: { "user-agent": "Mozilla/5.0 LarderLists" } });
  } catch (err) {
    return e.json(502, { message: "Couldn't download the picture: " + err });
  }
  if (res.statusCode >= 400) return e.json(502, { message: "The picture's site replied " + res.statusCode + "." });

  const headers = res.headers || {};
  const typeHeader = headers["Content-Type"] || headers["content-type"] || "";
  const type = String(Array.isArray(typeHeader) ? typeHeader[0] : typeHeader).toLowerCase();
  const ext = type.indexOf("png") >= 0 ? "png" : type.indexOf("webp") >= 0 ? "webp" : type.indexOf("jpeg") >= 0 || type.indexOf("jpg") >= 0 ? "jpg" : "";
  if (!ext) return e.json(400, { message: "That address isn't a JPEG, PNG or WebP picture." });
  if (!res.body || res.body.length > 10 * 1024 * 1024) return e.json(400, { message: "That picture is too big (over 10 MB)." });

  const file = $filesystem.fileFromBytes(res.body, "photo." + ext);
  record.set("photo", file);
  e.app.save(record);
  return e.json(200, { photo: record.getString("photo") });
}, $apis.requireAuth("users"));
