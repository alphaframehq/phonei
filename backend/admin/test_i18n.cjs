const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "static", "i18n.js"), "utf8");
const storageKey = "phonei.admin.preferences.v1";

function element(attributes = {}, children = 0) {
  return {
    attributes: {...attributes}, childElementCount: children, textContent: "original", value: "",
    getAttribute(key) { return this.attributes[key] ?? null; },
    setAttribute(key, value) { this.attributes[key] = value; }
  };
}
function harness(stored, blocked = false) {
  const storage = new Map(stored === undefined ? [] : [[storageKey, stored]]);
  const events = [];
  const elements = [
    element({"data-i18n":"sign_in"}),
    element({"data-i18n":"sign_in"}, 1),
    element({"data-i18n-aria-label":"language", "data-i18n-placeholder":"operator_placeholder",
      "data-i18n-title":"preferences"}),
    element({"data-i18n":"unregistered_key"}),
  ];
  const controls = Object.fromEntries(["language", "theme", "density"].map(key => ["admin-"+key, element()]));
  const root = {lang:"", dataset:{}};
  const document = {
    readyState: "complete", documentElement: root,
    querySelectorAll(selector) { return elements.filter(e => e.getAttribute(selector.slice(1,-1)) !== null); },
    getElementById(id) { return controls[id] || null; },
    dispatchEvent(event) { events.push(event); },
  };
  const window = {localStorage: {
    getItem(key) { if (blocked) throw Error("blocked"); return storage.get(key) ?? null; },
    setItem(key, value) { if (blocked) throw Error("blocked"); storage.set(key, value); },
    removeItem(key) { if (blocked) throw Error("blocked"); storage.delete(key); }
  }};
  vm.runInNewContext(source, {window, document, CustomEvent: class {
    constructor(type, init) { this.type = type; this.detail = init.detail; }
  }});
  return {api:window.PhoneiAdminI18n, root, storage, events, elements, controls};
}
const plain = obj => JSON.parse(JSON.stringify(obj));

test("default English, fixed leaf text and accessible attributes; never replace nested control", () => {
  const {api, root, elements, storage} = harness();
  assert.deepEqual(plain(api.getPreferences()), {language:"en", theme:"system", density:"comfortable"});
  assert.equal(root.lang, "en");
  assert.equal(elements[0].textContent, "Sign in");
  assert.equal(elements[1].textContent, "original");
  assert.equal(elements[2].attributes["aria-label"], "Language");
  assert.equal(elements[2].attributes.placeholder, "Enter operator ID");
  assert.equal(elements[3].textContent, "original");
  assert.equal(storage.size, 0);
});

test("Hindi switch preserves technical content, updates root, controls and accessible names", () => {
  const {api, root, elements, controls, events, storage} = harness();
  assert.equal(api.setLanguage("hi"), true);
  assert.equal(root.lang, "hi");
  assert.equal(elements[0].textContent, "साइन इन करें");
  assert.equal(elements[2].attributes["aria-label"], "भाषा");
  assert.equal(elements[2].attributes.placeholder, "ऑपरेटर आईडी डालें");
  assert.equal(controls["admin-language"].value, "hi");
  assert.equal(events[0].type, "phonei:admin-language");
  assert.deepEqual(plain(events[0].detail), {language:"hi"});
  assert.equal(api.setTheme("dark"), true);
  assert.equal(api.setDensity("compact"), true);
  assert.deepEqual(plain(api.getPreferences()), {language:"hi", theme:"dark", density:"compact"});
  assert.equal(root.dataset.theme, "dark");
  assert.equal(root.dataset.density, "compact");
  assert.deepEqual(JSON.parse(storage.get(storageKey)), {language:"hi", theme:"dark", density:"compact"});
  const snapshot = api.getPreferences();
  snapshot.language = "en";
  assert.equal(api.getPreferences().language, "hi");
});

test("restore, strict whitelist and reset remove only our display preferences", () => {
  const {api, storage, root} = harness(JSON.stringify({language:"hi",theme:"dark",density:"compact",password:"not-a-preference"}));
  assert.deepEqual(plain(api.getPreferences()), {language:"hi",theme:"dark",density:"compact"});
  assert.equal(api.setLanguage("fr"), false);
  assert.equal(api.setTheme("javascript:bad"), false);
  assert.equal(api.setDensity(null), false);
  assert.equal(api.setLanguage("__proto__"), false);
  assert.equal(root.lang, "hi");
  storage.set("unrelated", "keep");
  api.setTheme("light");
  assert.deepEqual(JSON.parse(storage.get(storageKey)), {language:"hi",theme:"light",density:"compact"});
  api.resetPreferences();
  assert.equal(storage.has(storageKey), false);
  assert.equal(storage.get("unrelated"), "keep");
  assert.deepEqual(plain(api.getPreferences()), {language:"en",theme:"system",density:"comfortable"});
  assert.equal(root.lang, "en");
});

test("malformed, partly invalid and denied storage fail safely", () => {
  assert.deepEqual(plain(harness("{not json").api.getPreferences()), {language:"en",theme:"system",density:"comfortable"});
  assert.deepEqual(plain(harness(JSON.stringify({language:"ar", theme:"dark", density:"bad"})).api.getPreferences()),
    {language:"en",theme:"dark",density:"comfortable"});
  const blocked = harness(undefined, true);
  assert.equal(blocked.api.setLanguage("hi"), true);
  assert.equal(blocked.root.lang, "hi");
  blocked.api.resetPreferences();
  assert.equal(blocked.root.lang, "en");
});

test("message substitutions remain literal, and unknown keys never echo remote text", () => {
  const {api} = harness();
  const suspect = "<img src=x onerror='bad()'>";
  assert.equal(api.t("signed_in_as", {operator:suspect, role:"read only"}), "Signed in as "+suspect+" (read only)");
  assert.equal(api.t("revoke_confirm", {installation:"synthetic-test-001"}), "Revoke access for installation synthetic-test-001?");
  assert.equal(api.t(suspect), api.t("generic_error"));
  assert.equal(api.t("__proto__"), api.t("generic_error"));
  assert.equal(api.t("revoke_confirm", null), "Revoke access for installation {installation}?");
  api.setLanguage("hi");
  assert.equal(api.t("revoke_confirm", {installation:"synthetic-test-001"}), "इंस्टॉलेशन synthetic-test-001 की पहुँच रद्द करें?");
  assert.ok(api.t("signed_in_as",{operator:suspect,role:api.t("role_admin")}).includes(suspect));
});

test("all fixed catalog entries provide nonempty English and Hindi text", () => {
  const {api} = harness();
  const keys = [...source.matchAll(/^\s{4}([a-z_]+): \[/gm)].map(match => match[1]);
  assert.ok(keys.length >= 100);
  assert.equal(new Set(keys).size, keys.length);
  const params = {operator:"synthetic-operator", role:"test-role", installation:"synthetic-installation"};
  for (const key of keys) {
    assert.ok(api.t(key, params).trim(), "missing English "+key);
    assert.doesNotMatch(api.t(key, params), /\{[A-Za-z][A-Za-z0-9_]*\}/, "unresolved English placeholder "+key);
  }
  api.setLanguage("hi");
  for (const key of keys) {
    assert.ok(api.t(key, params).trim(), "missing Hindi "+key);
    assert.doesNotMatch(api.t(key, params), /\{[A-Za-z][A-Za-z0-9_]*\}/, "unresolved Hindi placeholder "+key);
    if (key !== "english") assert.match(api.t(key, params), /[\u0900-\u097f]/, "missing Hindi script "+key);
  }
});
