// Small helpers for building the page. Text is always set as text (never as HTML), so names and
// recipes can't inject anything into the page.

/**
 * h("div", { class: "row", onclick: fn }, "text", child, [more, children])
 * Attributes starting with "on" become event listeners; false/null attributes and children are skipped.
 */
export function h(tag, attrs, ...children) {
  const el = document.createElement(tag);
  if (attrs) {
    for (const [key, value] of Object.entries(attrs)) {
      if (value === false || value == null) continue;
      if (key.startsWith("on") && typeof value === "function") el.addEventListener(key.slice(2), value);
      else if (key === "class") el.className = value;
      else if (key === "style" && typeof value === "object") Object.assign(el.style, value);
      else if (key === "value") el.value = value;
      else if (key === "checked") el.checked = !!value;
      else if (key === "dataset") Object.assign(el.dataset, value);
      else el.setAttribute(key, value === true ? "" : String(value));
    }
  }
  append(el, children);
  return el;
}

function append(el, children) {
  for (const child of children) {
    if (child == null || child === false) continue;
    if (Array.isArray(child)) append(el, child);
    else if (child instanceof Node) el.appendChild(child);
    else el.appendChild(document.createTextNode(String(child)));
  }
}

/** Replaces everything inside [el]. */
export function fill(el, ...children) {
  el.replaceChildren();
  append(el, children);
  return el;
}

/** A modal dialog. [build](close) returns its contents. Resolves with what close() was given. */
export function dialog(title, build, { wide = false } = {}) {
  return new Promise((resolve) => {
    const box = h("dialog", { class: wide ? "modal wide" : "modal" });
    const close = (value) => {
      box.close();
      box.remove();
      resolve(value);
    };
    box.addEventListener("cancel", (e) => { e.preventDefault(); close(undefined); });
    box.addEventListener("click", (e) => { if (e.target === box) close(undefined); });
    fill(box, h("div", { class: "modal-body" }, h("h2", null, title), build(close)));
    document.body.appendChild(box);
    box.showModal();
    const first = box.querySelector("input:not([type=checkbox]):not([type=radio]), textarea, select");
    if (first) first.focus();
  });
}

/** Asks a yes/no question. */
export function confirmBox(title, message, yes = "OK", { danger = false } = {}) {
  return dialog(title, (close) => [
    message ? h("p", null, message) : null,
    h("div", { class: "actions" },
      h("button", { class: "text", onclick: () => close(false) }, "Cancel"),
      h("button", { class: danger ? "danger" : "primary", onclick: () => close(true) }, yes)),
  ]);
}

let toastTimer = null;
let toastAt = 0;

/** On moving to another page: hides a notice that's been up for a while (it was about the last page). */
export function hideOldToast() {
  const bar = document.getElementById("toast");
  if (bar && Date.now() - toastAt > 1500) bar.classList.remove("show");
}

/** A short message at the bottom of the screen, with an optional button (like Undo). */
export function toast(message, action) {
  let bar = document.getElementById("toast");
  if (!bar) {
    bar = h("div", { id: "toast", role: "status" });
    document.body.appendChild(bar);
  }
  fill(bar, h("span", null, message),
    action ? h("button", { class: "text", onclick: () => { hide(); action.run(); } }, action.label) : null);
  bar.classList.add("show");
  toastAt = Date.now();
  clearTimeout(toastTimer);
  const hide = () => bar.classList.remove("show");
  toastTimer = setTimeout(hide, action ? 7000 : 4000);
}

/** Turns an error from the server (or anything else) into a sentence to show. */
export function errorText(err) {
  if (!err) return "Something went wrong.";
  return err.message || String(err);
}

/** "2 items", "1 item". */
export function plural(n, one, many = one + "s") {
  return `${n} ${n === 1 ? one : many}`;
}
