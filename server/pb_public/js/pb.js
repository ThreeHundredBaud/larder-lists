// A small PocketBase client for the web app: signing in, records, live updates and files.
// It talks to the server the page came from, so it needs no settings.

const TOKEN_KEY = "larder.token";
const USER_KEY = "larder.user";

export class ApiError extends Error {
  constructor(status, data) {
    super((data && data.message) || `The server replied ${status}`);
    this.status = status;
    this.data = data || {};
  }
}

function readStored(key) {
  try { return localStorage.getItem(key); } catch (_) { return null; }
}
function writeStored(key, value) {
  try {
    if (value == null) localStorage.removeItem(key); else localStorage.setItem(key, value);
  } catch (_) { /* private browsing: stays signed in until the tab closes */ }
}

export const pb = {
  token: readStored(TOKEN_KEY),
  user: (() => { try { return JSON.parse(readStored(USER_KEY) || "null"); } catch (_) { return null; } })(),

  get signedIn() { return !!(this.token && this.user); },

  saveAuth(token, user) {
    this.token = token;
    this.user = user;
    writeStored(TOKEN_KEY, token);
    writeStored(USER_KEY, user ? JSON.stringify(user) : null);
  },

  signOut() {
    this.saveAuth(null, null);
    this.closeRealtime();
  },

  /** A JSON request to the server. Throws ApiError for error replies. */
  async send(method, path, body, { form = false } = {}) {
    const headers = {};
    if (this.token) headers["Authorization"] = this.token;
    let payload;
    if (form) payload = body;
    else if (body !== undefined) {
      headers["Content-Type"] = "application/json";
      payload = JSON.stringify(body);
    }
    let res;
    try {
      res = await fetch(path, { method, headers, body: payload });
    } catch (_) {
      throw new ApiError(0, { message: "Couldn't reach your Larder server. Check your connection." });
    }
    const text = await res.text();
    let data = null;
    if (text) { try { data = JSON.parse(text); } catch (_) { data = { message: text.slice(0, 300) }; } }
    if (!res.ok) {
      // A sign-in that has run out: sign out so the sign-in page shows.
      if (res.status === 401 && this.token && !path.includes("auth-with-password")) {
        this.signOut();
        this.onSignedOut && this.onSignedOut();
      }
      throw new ApiError(res.status, data);
    }
    return data;
  },

  async signIn(email, password) {
    const data = await this.send("POST", "/api/collections/users/auth-with-password", { identity: email, password });
    this.saveAuth(data.token, data.record);
    return data.record;
  },

  /** Renews the sign-in so it doesn't run out while the page stays open. */
  async refresh() {
    if (!this.token) return;
    const data = await this.send("POST", "/api/collections/users/auth-refresh");
    this.saveAuth(data.token, data.record);
  },

  /** Every record in a collection that you can see. */
  async listAll(collection) {
    const out = [];
    for (let page = 1; ; page++) {
      const data = await this.send("GET", `/api/collections/${collection}/records?page=${page}&perPage=500&skipTotal=1`);
      out.push(...(data.items || []));
      if (!data.items || data.items.length < 500) return out;
    }
  },

  create(collection, body) { return this.send("POST", `/api/collections/${collection}/records`, body); },
  update(collection, id, body) { return this.send("PATCH", `/api/collections/${collection}/records/${id}`, body); },
  remove(collection, id) { return this.send("DELETE", `/api/collections/${collection}/records/${id}`); },

  /** Uploads a file (a Blob) into a record's file field. Returns the record. */
  uploadFile(collection, id, field, blob, filename) {
    const form = new FormData();
    form.append(field, blob, filename);
    return this.send("PATCH", `/api/collections/${collection}/records/${id}`, form, { form: true });
  },

  // ---- Protected files (recipe photos) ----------------------------------------

  fileToken: null,
  fileTokenAt: 0,

  /** A short-lived token for viewing protected files, renewed every couple of minutes. */
  async getFileToken() {
    if (this.fileToken && Date.now() - this.fileTokenAt < 100 * 1000) return this.fileToken;
    const data = await this.send("POST", "/api/files/token");
    this.fileToken = data.token;
    this.fileTokenAt = Date.now();
    return this.fileToken;
  },

  fileUrl(collection, id, name, token, thumb) {
    let url = `/api/files/${collection}/${id}/${encodeURIComponent(name)}?token=${encodeURIComponent(token)}`;
    if (thumb) url += `&thumb=${thumb}`;
    return url;
  },

  // ---- Live updates -------------------------------------------------------------

  source: null,
  realtimeTopics: [],
  onRecordChange: null,
  retryTimer: null,

  /** Listens for changes to [topics] (collection names); [onChange](collection, action, record) for each. */
  openRealtime(topics, onChange, onReconnect) {
    this.closeRealtime();
    this.realtimeTopics = topics;
    this.onRecordChange = onChange;
    const source = new EventSource("/api/realtime");
    this.source = source;
    let connectedBefore = false;
    source.addEventListener("PB_CONNECT", async (event) => {
      let clientId = "";
      try { clientId = JSON.parse(event.data).clientId; } catch (_) { clientId = event.lastEventId; }
      try {
        await this.send("POST", "/api/realtime", { clientId, subscriptions: topics.map((t) => `${t}/*`) });
      } catch (err) {
        console.warn("Live updates couldn't start", err);
      }
      // After a dropped connection, changes may have been missed while it was down.
      if (connectedBefore && onReconnect) onReconnect();
      connectedBefore = true;
    });
    for (const topic of topics) {
      source.addEventListener(`${topic}/*`, (event) => {
        try {
          const msg = JSON.parse(event.data);
          onChange(topic, msg.action, msg.record);
        } catch (err) {
          console.warn("Bad live update", err);
        }
      });
    }
    // EventSource reconnects by itself; PB_CONNECT then arrives again with a new client id.
    source.onerror = () => {};
  },

  closeRealtime() {
    if (this.source) this.source.close();
    this.source = null;
  },
};

/** 15-character lowercase ids, the same format PocketBase uses (so a new recipe's id is known before it's saved). */
export function newId() {
  const alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
  const bytes = new Uint8Array(15);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => alphabet[b % alphabet.length]).join("");
}
