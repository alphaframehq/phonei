/* Phonei private Admin: same-origin API, text-only rendering, no operator/token persistence. */
(() => {
  "use strict";
  const I = window.PhoneiAdminI18n;
  const byId = id => document.getElementById(id);
  const t = (key, params) => I.t(key, params);
  const state = { session: null, view: "overview", overview: null, items: [], events: [],
    cursor: null, history: [], next: null, notice: null, target: null, reauthNeeded: false, reauthError:null };
  const apiRoot = "/admin/api/v1";
  let generation=0;
  let agent;
  const knownErrors = new Set(["session_expired","bad_login","forbidden","invalid_request","busy",
    "generic_error","network_error","revoke_not_found","audit_pending","reauth_required","reauth_failed",
    "agent_unavailable","unauthorized","not_found","unavailable","limit_reached","proposal_conflict","invalid_size"]);

  class ApiError extends Error {
    constructor(code, status) { super(code); this.code = code; this.status = status; }
  }
  function node(tag, text, className) {
    const el = document.createElement(tag);
    if (text != null) el.textContent = text;
    if (className) el.className = className;
    return el;
  }
  function allowed(scope) {
    return !!state.session && Array.isArray(state.session.operator.scopes) && state.session.operator.scopes.includes(scope);
  }
  function date(value) {
    if (typeof value !== "string") return t("unavailable");
    const parsed = new Date(value);
    if (Number.isNaN(parsed.getTime())) return t("unavailable");
    return new Intl.DateTimeFormat(I.getPreferences().language, {
      dateStyle: "medium", timeStyle: "short", timeZone: "UTC"
    }).format(parsed) + " UTC";
  }
  function number(value) {
    return Number.isFinite(value) ? new Intl.NumberFormat(I.getPreferences().language).format(value) : t("unavailable");
  }
  function notify(key, params) {
    state.notice = { key, params };
    renderNotice();
  }
  function clearNotice() { state.notice = null; renderNotice(); }
  function renderNotice() {
    const box = byId("notice");
    box.hidden = !state.notice;
    box.textContent = state.notice ? t(state.notice.key, state.notice.params) : "";
  }

  async function api(path, body, csrfOverride) {
    const options = { method: body === undefined ? "GET" : "POST", credentials: "same-origin",
      cache: "no-store", headers: { "Accept": "application/json" } };
    if (body !== undefined) {
      options.headers["Content-Type"] = "application/json";
      options.headers["X-CSRF-Token"] = csrfOverride || (state.session && state.session.csrf) || "";
      options.body = JSON.stringify(body);
    }
    let response, data;
    try {
      response = await fetch(apiRoot + path, options);
      data = await response.json();
    } catch (_) { throw new ApiError("network_error", 0); }
    if (!response.ok) {
      const code = data && knownErrors.has(data.error) ? data.error : "generic_error";
      throw new ApiError(code, response.status);
    }
    return data;
  }
  function clearSession() {
    generation++;
    if (agent) agent.clear();
    Object.assign(state, { session: null, overview: null, items: [], events: [],
      cursor: null, history: [], next: null, view: "overview", target: null, reauthNeeded:false, reauthError:null });
    if (byId("revoke-dialog").open) byId("revoke-dialog").close();
    byId("overview-content").replaceChildren();
    byId("installation-list").replaceChildren();
    byId("audit-list").replaceChildren();
    render();
  }
  function handle(error) {
    const key = error instanceof ApiError ? error.code : "generic_error";
    if (error instanceof ApiError && error.status === 401 && state.session) {
      clearSession();
      notify("session_expired");
      byId("operator").focus();
    } else notify(key);
  }

  function pairs(values) {
    const list = node("dl");
    values.forEach(([key, value, className]) => list.append(node("dt", t(key)), node("dd", value, className)));
    return list;
  }
  function card(title, values) {
    const section = node("section", null, "card");
    section.append(node("h2", t(title)), pairs(values));
    return section;
  }
  function renderOverview() {
    const target = byId("overview-content");
    target.replaceChildren();
    const v = state.overview;
    if (!v) { target.append(node("p", t("loading"), "muted")); return; }
    target.append(
      card("installations", [["active",number(v.sessions.active)],["expired",number(v.sessions.expired)],
        ["total",number(v.sessions.total)],["revoked_console",number(v.sessions.revoked_by_console)]]),
      card("daily_calls", [["reserved_calls",number(v.quota.reserved_today)],["global_limit",number(v.quota.global_limit)],
        ["install_limit",number(v.quota.install_limit)],["resets_at",date(v.quota.resets_at)]]),
      card("health", [["database",t(v.health.database === "ready" ? "ready" : "unavailable")]]));
    const provider = v.provider;
    const panel = card("provider_status", [["status",t(provider.configured === null ? "provider_unknown" :
      provider.configured ? "provider_configured" : "provider_not_configured")],
      ["last_checked",provider.checked_at ? date(provider.checked_at) : t("provider_unknown")]]);
    panel.append(node("p", t(provider.source === "operator_reported" ? "provider_reported" : "provider_unknown"), "muted"));
    if (provider.roles) {
      const details = node("details");
      details.append(node("summary", t("provider_roles")));
      details.append(pairs(["main","fast","analysis","localize"].map(role =>
        ["provider_role_"+role,t(provider.roles[role] ? "provider_configured" : "provider_not_configured")])));
      panel.append(details);
    }
    target.append(panel);
  }

  function renderInstallations() {
    const list = byId("installation-list");
    list.replaceChildren();
    byId("install-guidance").textContent = allowed("revoke") ? t("revoke_warning") : t("read_only_list");
    if (!state.items.length) list.append(node("li", t("no_installations"), "card"));
    state.items.forEach(item => {
      const record = node("li", null, "record");
      record.append(node("h2", item.installation_id, "identifier"), pairs([
        ["status",t(item.state === "active" ? "active" : "expired")],
        ["expiry",date(item.expires_at)],
        ["usage",number(item.reserved_today) + " / " + number(item.install_limit)]
      ]));
      if (allowed("revoke")) {
        const revoke = node("button", t("revoke"), "secondary");
        revoke.type = "button";
        revoke.setAttribute("aria-label",t("revoke_confirm", {installation:item.installation_id}));
        revoke.addEventListener("click", () => openRevoke(item.installation_id));
        record.append(revoke);
      }
      list.append(record);
    });
    byId("prev-button").disabled = state.history.length === 0;
    byId("next-button").disabled = !state.next;
  }

  function renderAudit() {
    const list = byId("audit-list");
    list.replaceChildren();
    if (!state.events.length) list.append(node("li", t("no_events"), "card"));
    const results = {requested:"audit_requested",revoked:"audit_revoked",not_found:"audit_missing",failed:"audit_failed"};
    state.events.forEach(event => {
      const record = node("li", null, "record");
      record.append(node("h2",t(results[event.result] || "generic_error")), pairs([
        ["when",date(event.at)],["actor",event.actor,"identifier"],["action",t("revoke")],
        ["target",event.target,"identifier"]
      ]));
      list.append(record);
    });
  }
  function render() {
    I.apply(document);
    byId("login-panel").hidden = !!state.session;
    byId("dashboard").hidden = !state.session;
    renderNotice();
    if (!state.session) return;
    byId("actor").textContent = t("signed_in_as", {operator:state.session.operator.id,
      role:t("role_"+state.session.operator.role)});
    byId("nav-installations").hidden = !allowed("installations");
    byId("nav-audit").hidden = !allowed("audit");
    byId("nav-agent").hidden = !agent.available();
    byId("nav-agent").textContent = agent["t"]("title");
    byId("view-agent").setAttribute("aria-label",agent["t"]("title"));
    ["overview","installations","audit","agent"].forEach(view => {
      const selected = state.view === view;
      byId("view-"+view).hidden = !selected;
      const nav = byId("nav-"+view);
      if (selected) nav.setAttribute("aria-current","page"); else nav.removeAttribute("aria-current");
    });
    byId("dashboard-heading").textContent = state.view==="agent" ? agent["t"]("title") : t(state.view);
    if (state.view === "overview") renderOverview();
    else if (state.view === "installations") renderInstallations();
    else if (state.view === "audit") renderAudit();
    else if (state.view === "agent") agent.render();
    if (state.target && byId("revoke-dialog").open)
      byId("revoke-impact").textContent = t("revoke_confirm",{installation:state.target});
    byId("revoke-auth-error").textContent = state.reauthError ? t(state.reauthError) : "";
  }

  async function refresh(view=state.view) {
    if (!state.session) return;
    const button = byId("refresh-button");
    button.disabled = true;
    try {
      if (view === "overview") state.overview = await api("/overview");
      else if (view === "installations" && allowed("installations")) {
        const result = await api("/installations" + (state.cursor ? "?cursor=" + encodeURIComponent(state.cursor) : ""));
        state.items = result.items;
        state.next = result.next_cursor;
      } else if (view === "audit" && allowed("audit")) state.events = (await api("/audit")).events;
      render();
    } catch (error) { handle(error); }
    finally { button.disabled = false; }
  }

  async function setView(view) {
    if (!["overview","installations","audit","agent"].includes(view) ||
        (view === "agent" ? !agent.available() : (view !== "overview" && !allowed(view)))) return;
    if (view === "installations") { state.cursor=null; state.history=[]; state.next=null; state.items=[]; }
    state.view = view;
    clearNotice();
    render();
    await refresh(view);
  }

  async function signin(event) {
    event.preventDefault();
    clearNotice();
    const button = byId("login-button");
    const operator = byId("operator").value;
    const secret = byId("password").value;
    byId("password").value = "";
    button.disabled = true;
    try {
      const challenge = await api("/auth/challenge");
      state.session = await api("/auth/login", {operator, password:secret}, challenge.csrf);
      generation++; agent.clear();
      byId("operator").value = "";
      state.view = "overview";
      render();
      byId("dashboard-heading").focus();
      await refresh();
      await discoverAgent();
    } catch(error) { handle(error); }
    finally { button.disabled=false; }
  }
  async function logout() {
    byId("logout-button").disabled=true;
    try {
      await api("/auth/logout",{});
      clearSession();
      notify("logout_success");
      byId("operator").focus();
    } catch(error) { handle(error); }
    finally { byId("logout-button").disabled=false; }
  }

  function openRevoke(installation) {
    if (!allowed("revoke")) return;
    state.target = installation;
    state.reauthNeeded=false;
    state.reauthError=null;
    byId("revoke-auth-error").textContent="";
    byId("reauth-fields").hidden=true;
    byId("revoke-password").value="";
    const dialog = byId("revoke-dialog");
    byId("revoke-impact").textContent = t("revoke_confirm",{installation});
    dialog.showModal();
    byId("revoke-cancel").focus();
  }
  async function confirmRevoke() {
    const installation = state.target;
    if (!installation || !allowed("revoke")) return;
    const confirm = byId("revoke-confirm"), cancel = byId("revoke-cancel");
    if (state.reauthNeeded && !byId("revoke-password").value) {
      byId("revoke-password").focus();
      return;
    }
    confirm.disabled=true; cancel.disabled=true;
    let keepDialog=false;
    try {
      if (state.reauthNeeded) {
        const secret=byId("revoke-password").value;
        byId("revoke-password").value="";
        state.session=await api("/auth/reauth",{password:secret});
        state.reauthNeeded=false;
        state.reauthError=null;
        byId("reauth-fields").hidden=true;
      }
      await api("/installations/revoke",{installation_id:installation,confirm:true});
      byId("revoke-dialog").close();
      notify("revoke_success");
      await refresh("installations");
    } catch(error) {
      if (error instanceof ApiError && (error.code==="reauth_required" || error.code==="reauth_failed")) {
        keepDialog=true;
        state.reauthNeeded=true;
        byId("reauth-fields").hidden=false;
        state.reauthError=error.code;
        byId("revoke-auth-error").textContent=t(error.code);
        byId("revoke-password").focus();
        return;
      }
      if (byId("revoke-dialog").open) byId("revoke-dialog").close();
      handle(error);
      // The request may have completed even if an audit or network response failed.
      // Read fresh state; never automatically retry the mutation.
      if (state.session) await refresh("installations");
    } finally { confirm.disabled=false; cancel.disabled=false; if(!keepDialog)state.target=null; }
  }

  byId("login-form").addEventListener("submit",signin);
  byId("logout-button").addEventListener("click",logout);
  byId("refresh-button").addEventListener("click",() => {clearNotice(); refresh();});
  document.querySelectorAll("[data-view]").forEach(button => button.addEventListener("click",() => setView(button.dataset.view)));
  byId("next-button").addEventListener("click",() => {
    if (!state.next) return;
    state.history.push(state.cursor); state.cursor=state.next; refresh("installations");
  });
  byId("prev-button").addEventListener("click",() => {
    if (!state.history.length) return;
    state.cursor=state.history.pop(); refresh("installations");
  });
  byId("revoke-cancel").addEventListener("click",() => byId("revoke-dialog").close());
  byId("revoke-confirm").addEventListener("click",confirmRevoke);
  byId("revoke-dialog").addEventListener("cancel",event => { if(byId("revoke-confirm").disabled)event.preventDefault(); });
  byId("revoke-dialog").addEventListener("close",() => { state.target=null; state.reauthNeeded=false; state.reauthError=null; byId("revoke-password").value=""; });
  byId("admin-language").addEventListener("change",event => I.setLanguage(event.target.value));
  byId("admin-theme").addEventListener("change",event => I.setTheme(event.target.value));
  byId("admin-density").addEventListener("change",event => I.setDensity(event.target.value));
  byId("admin-preferences-reset").addEventListener("click",() => { I.resetPreferences(); render(); });
  document.addEventListener("phonei:admin-language",render);

  // Agent routes share the actual authenticated cookie and CSRF, not an agent bearer.
  agent=window.PhoneiAdminAgent.create({
    root:byId("view-agent"),
    api:async (route,body) => {
      const current=generation;
      try {
        const data=await api("/agent/"+route,body);
        if (current!==generation || !state.session) throw new ApiError("session_expired",401);
        return data;
      } catch(error) {
        if (current===generation && error instanceof ApiError && error.status===401) handle(error);
        throw error;
      }
    },
    stepUp:async password => {
      const current=generation;
      try {
        const session=await api("/auth/reauth",{password});
        if (current!==generation || !state.session) throw new ApiError("session_expired",401);
        state.session=session;
      } catch(error) {
        if (current===generation && error instanceof ApiError && error.status===401) handle(error);
        throw error;
      }
    }
  });
  async function discoverAgent() {
    const current=generation;
    await agent.discover();
    if (current===generation && state.session) render();
  }
  render();
  api("/auth/session").then(async session => {
    state.session=session; generation++; agent.clear(); render();
    await refresh(); await discoverAgent();
  })
    .catch(error => { if (!(error instanceof ApiError && error.status === 401)) handle(error); });
})();
