/* Fixed English/Hindi admin UI messages and nonsecret display preferences. */
(() => {
  "use strict";

  const messages = Object.freeze({
    app_title: ["Phonei Admin", "Phonei व्यवस्थापक"],
    staging_badge: ["Private staging", "निजी परीक्षण परिवेश"],
    sign_in: ["Sign in", "साइन इन करें"],
    operator: ["Operator", "ऑपरेटर"],
    password: ["Password", "पासवर्ड"],
    sign_in_help: ["Sign in with your separately provisioned local operator identity.", "साइन इन करने के लिए अलग से बनाए गए अपने स्थानीय ऑपरेटर खाते का उपयोग करें।"],
    sign_out: ["Sign out", "साइन आउट करें"],
    session_expired: ["Your session has expired. Sign in again.", "आपका सत्र समाप्त हो गया है। फिर से साइन इन करें।"],
    overview: ["Overview", "सारांश"],
    installations: ["Installations", "इंस्टॉलेशन"],
    audit: ["Audit log", "ऑडिट लॉग"],
    provider_status: ["Provider status", "प्रदाता की स्थिति"],
    provider_unknown: ["Unknown", "अज्ञात"],
    provider_configured: ["Configured", "कॉन्फ़िगर किया गया"],
    provider_not_configured: ["Not configured", "कॉन्फ़िगर नहीं किया गया"],
    provider_reported: ["Operator-reported status, not live-verified.", "ऑपरेटर द्वारा बताई गई स्थिति, लाइव जाँच नहीं की गई है।"],
    active: ["Active", "सक्रिय"],
    expired: ["Expired", "समाप्त"],
    total: ["Total", "कुल"],
    daily_calls: ["Daily calls", "दैनिक अनुरोध"],
    global_limit: ["Global limit", "कुल सीमा"],
    install_limit: ["Per-installation limit", "हर इंस्टॉलेशन की सीमा"],
    resets_at: ["Resets at", "रीसेट का समय"],
    health: ["Service health", "सेवा की स्थिति"],
    database: ["Database", "डेटाबेस"],
    ready: ["Ready", "तैयार"],
    unavailable: ["Unavailable", "उपलब्ध नहीं"],
    refresh: ["Refresh", "रीफ़्रेश करें"],
    no_installations: ["No installations found.", "कोई इंस्टॉलेशन नहीं मिला।"],
    no_events: ["No audit events found.", "कोई ऑडिट घटना नहीं मिली।"],
    installation_id: ["Installation ID", "इंस्टॉलेशन आईडी"],
    status: ["Status", "स्थिति"],
    expiry: ["Expiry", "समाप्ति"],
    usage: ["Usage", "उपयोग"],
    revoke: ["Revoke access", "पहुँच रद्द करें"],
    revoke_confirm: ["Revoke access for installation {installation}?", "इंस्टॉलेशन {installation} की पहुँच रद्द करें?"],
    revoke_success: ["Installation access revoked.", "इंस्टॉलेशन की पहुँच रद्द कर दी गई है।"],
    revoke_not_found: ["Installation not found.", "इंस्टॉलेशन नहीं मिला।"],
    cancel: ["Cancel", "रद्द करें"],
    confirm: ["Confirm", "पुष्टि करें"],
    next: ["Next", "अगला"],
    previous: ["Previous", "पिछला"],
    role_owner: ["Owner", "स्वामी"],
    role_admin: ["Admin", "व्यवस्थापक"],
    role_support: ["Support", "सहायता"],
    role_read_only: ["Read only", "केवल पढ़ने की अनुमति"],
    loading: ["Loading…", "लोड हो रहा है…"],
    signed_in_as: ["Signed in as {operator} ({role})", "{operator} ({role}) के रूप में साइन इन किया है"],
    forbidden: ["You do not have permission to do this.", "आपको यह कार्रवाई करने की अनुमति नहीं है।"],
    bad_login: ["Invalid operator or password.", "ऑपरेटर या पासवर्ड सही नहीं है।"],
    invalid_request: ["Invalid request.", "अनुरोध अमान्य है।"],
    busy: ["The service is busy. Try again shortly.", "सेवा व्यस्त है। थोड़ी देर बाद फिर कोशिश करें।"],
    generic_error: ["Something went wrong. Try again.", "कुछ गड़बड़ हुई। फिर से कोशिश करें।"],
    network_error: ["Could not connect to the server. Try again.", "सर्वर से कनेक्ट नहीं हो सका। फिर से कोशिश करें।"],
    language: ["Language", "भाषा"],
    english: ["English", "English"],
    hindi: ["हिन्दी", "हिन्दी"],
    theme: ["Theme", "थीम"],
    system: ["System", "सिस्टम के अनुसार"],
    light: ["Light", "हल्की"],
    dark: ["Dark", "गहरी"],
    density: ["Display density", "प्रदर्शन का घनत्व"],
    comfortable: ["Comfortable", "आरामदायक"],
    compact: ["Compact", "सघन"],
    reset_preferences: ["Reset display preferences", "प्रदर्शन की प्राथमिकताएँ रीसेट करें"],
    no_access: ["You do not have access to this section.", "आपको इस अनुभाग की पहुँच नहीं है।"],
    audit_requested: ["Revocation requested", "पहुँच रद्द करने का अनुरोध"],
    audit_revoked: ["Access revoked", "पहुँच रद्द की गई"],
    audit_missing: ["Installation not found", "इंस्टॉलेशन नहीं मिला"],
    audit_failed: ["Revocation failed", "पहुँच रद्द नहीं हो सकी"],
    when: ["When", "समय"],
    action: ["Action", "कार्रवाई"],
    actor: ["Operator", "ऑपरेटर"],
    target: ["Target", "लक्ष्य"],
    no_invite: ["Invitation issuance, role editing and provider changes are not available in this console.", "इस कंसोल में आमंत्रण जारी करने, भूमिकाएँ बदलने या प्रदाता बदलने की सुविधा नहीं है।"],
    staging_notice: ["Private loopback staging only. No public sign-up or provider calls from this console.", "केवल निजी स्थानीय परीक्षण परिवेश। इस कंसोल से सार्वजनिक साइन-अप या प्रदाता अनुरोध उपलब्ध नहीं हैं।"],
    skip_content: ["Skip to main content", "मुख्य सामग्री पर जाएँ"],
    preferences: ["Display preferences", "प्रदर्शन की प्राथमिकताएँ"],
    operator_placeholder: ["Enter operator ID", "ऑपरेटर आईडी डालें"],
    password_placeholder: ["Enter password", "पासवर्ड डालें"],
    password_help: ["Use your administrator account password.", "अपने व्यवस्थापक खाते का पासवर्ड डालें।"],
    role: ["Role", "भूमिका"],
    utc_note: ["All times are UTC.", "सभी समय UTC में हैं।"],
    reserved_calls: ["Reserved calls", "आरक्षित अनुरोध"],
    provider_reported_at: ["Provider status time", "प्रदाता की स्थिति का समय"],
    last_checked: ["Last checked", "पिछली जाँच"],
    read_only_status: ["Your access is read only.", "आपको केवल पढ़ने की अनुमति है।"],
    session_only: ["Session only", "केवल इस सत्र के लिए"],
    confirm_revoke: ["Confirm revocation", "पहुँच रद्द करने की पुष्टि करें"],
    close: ["Close", "बंद करें"],
    logout_success: ["You have signed out.", "आपने साइन आउट कर लिया है।"],
    login_expired: ["Sign-in session expired. Try again.", "साइन इन का सत्र समाप्त हो गया है। फिर से कोशिश करें।"],
    read_only_list: ["This list is read only.", "यह सूची केवल पढ़ने के लिए है।"],
    audit_pending: ["Audit entry pending", "ऑडिट प्रविष्टि लंबित है"],
    revoked_console: ["Revoked in this console", "इस कंसोल में पहुँच रद्द की गई"],
    provider_roles: ["Provider roles", "प्रदाता की भूमिकाएँ"],
    provider_role_main: ["Main", "मुख्य"],
    provider_role_fast: ["Fast", "त्वरित"],
    provider_role_analysis: ["Analysis", "विश्लेषण"],
    provider_role_localize: ["Localization", "स्थानीयकरण"],
    revoke_warning: ["A revoked token cannot start new calls. A call already reserved or in progress may finish; there is no automatic retry.", "रद्द किया गया टोकन नए अनुरोध शुरू नहीं कर सकता। पहले से आरक्षित या चल रहा अनुरोध पूरा हो सकता है; अपने आप दोबारा कोशिश नहीं की जाएगी।"],
    session_help: ["The local session ends on expiry or server restart. Sign in again when needed.", "स्थानीय सत्र की अवधि खत्म होने या सर्वर दोबारा चालू होने पर सत्र समाप्त हो जाता है। ज़रूरत होने पर फिर साइन इन करें।"],
    audit_note: ["This log covers actions in this console only.", "इस लॉग में केवल इस कंसोल की कार्रवाइयाँ दर्ज हैं।"],
    scope_single: ["Single private staging deployment; no tenant management.", "एक निजी परीक्षण परिनियोजन; अलग-अलग टेनेंट के प्रबंधन की सुविधा नहीं है।"],
    navigation: ["Navigation", "नेविगेशन"],
    panel_preferences: ["Panel preferences", "पैनल की प्राथमिकताएँ"],
    reauth_required: ["Confirm your operator secret before revoking access.", "पहुँच रद्द करने से पहले अपने ऑपरेटर खाते के पासवर्ड की पुष्टि करें।"],
    reauth_password: ["Operator secret", "ऑपरेटर खाते का पासवर्ड"],
    reauth_help: ["Your recent authentication has expired. Confirm your identity to continue.", "हाल की पहचान पुष्टि की अवधि समाप्त हो गई है। आगे बढ़ने के लिए अपनी पहचान की पुष्टि करें।"],
    reauth_failed: ["Identity confirmation failed. Check your operator secret and try again.", "पहचान की पुष्टि नहीं हो सकी। अपने ऑपरेटर खाते का पासवर्ड जाँचें और फिर कोशिश करें।"]
  });

  const storageKey = "phonei.admin.preferences.v1";
  const eventName = "phonei:admin-language";
  const defaults = Object.freeze({language: "en", theme: "system", density: "comfortable"});
  const allowed = Object.freeze({
    language: Object.freeze(["en", "hi"]),
    theme: Object.freeze(["system", "light", "dark"]),
    density: Object.freeze(["comfortable", "compact"])
  });
  const has = (object, key) => object != null && Object.prototype.hasOwnProperty.call(object, key);
  const valid = (key, value) => has(allowed, key) && typeof value === "string" && allowed[key].includes(value);

  function readPreferences() {
    const result = {...defaults};
    try {
      const stored = JSON.parse(window.localStorage.getItem(storageKey) || "null");
      if (stored && typeof stored === "object") {
        for (const key of Object.keys(defaults)) {
          if (has(stored, key) && valid(key, stored[key])) result[key] = stored[key];
        }
      }
    } catch (_) { /* Storage is optional; malformed data is ignored. */ }
    return result;
  }

  let preferences = readPreferences();

  function t(key, params = {}) {
    // Unknown keys are never displayed as untrusted server/user text.
    const entry = typeof key === "string" && has(messages, key) ? messages[key] : messages.generic_error;
    return entry[preferences.language === "hi" ? 1 : 0].replace(/\{([A-Za-z][A-Za-z0-9_]*)\}/g,
      (token, name) => has(params, name) && (typeof params[name] === "string" || typeof params[name] === "number")
        ? String(params[name]) : token);
  }

  function apply(root = document) {
    for (const element of root.querySelectorAll("[data-i18n]")) {
      const key = element.getAttribute("data-i18n");
      if (has(messages, key) && element.childElementCount === 0) {
        element.textContent = t(key);
      }
    }
    for (const attribute of ["aria-label", "placeholder", "title"]) {
      const data = "data-i18n-" + attribute;
      for (const element of root.querySelectorAll("[" + data + "]")) {
        const key = element.getAttribute(data);
        if (has(messages, key)) element.setAttribute(attribute, t(key));
      }
    }
    document.documentElement.lang = preferences.language;
    document.documentElement.dataset.theme = preferences.theme;
    document.documentElement.dataset.density = preferences.density;
    for (const key of Object.keys(defaults)) {
      const select = document.getElementById("admin-" + key);
      if (select) select.value = preferences[key];
    }
  }

  function setPreference(key, value) {
    if (!valid(key, value)) return false;
    const languageChanged = key === "language" && preferences.language !== value;
    preferences = {...preferences, [key]: value};
    try {
      // Serialized shape is deliberately constrained to exactly these nonsecret values.
      window.localStorage.setItem(storageKey, JSON.stringify(preferences));
    } catch (_) { /* Storage is optional. */ }
    apply();
    if (languageChanged) notify();
    return true;
  }

  function notify() {
    document.dispatchEvent(new CustomEvent(eventName, {detail: {language: preferences.language}}));
  }

  function resetPreferences() {
    const languageChanged = preferences.language !== defaults.language;
    preferences = {...defaults};
    try { window.localStorage.removeItem(storageKey); } catch (_) { /* Storage is optional. */ }
    apply();
    if (languageChanged) notify();
  }

  window.PhoneiAdminI18n = Object.freeze({
    t, apply,
    setLanguage: value => setPreference("language", value),
    setTheme: value => setPreference("theme", value),
    setDensity: value => setPreference("density", value),
    resetPreferences,
    getPreferences: () => ({...preferences}),
    eventName
  });
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => apply(), {once: true});
  } else {
    apply();
  }
})();
