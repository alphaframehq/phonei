/* Scoped deterministic Admin Agent: no free-form prompts, credentials or live model. */
(() => {
  "use strict";
  const catalog = {
    title:["Admin Agent","एडमिन एजेंट"],
    intro:["Deterministic demo planner only. No live AI, provider call, or deployment.","केवल निश्चित नियमों वाला डेमो प्लानर। लाइव एआई, प्रदाता कॉल या डिप्लॉयमेंट नहीं।"],
    noAccess:["No Agent tools are available for this operator.","इस ऑपरेटर के लिए एजेंट टूल उपलब्ध नहीं हैं।"],
    scope:["Granted staging tenant","अनुमत स्टेजिंग टेनेंट"],
    installation:["Exact installation ID","सटीक इंस्टॉलेशन आईडी"],
    inspect:["Inspect granted installation","अनुमत इंस्टॉलेशन की स्थिति देखें"],
    revoke:["Propose session revocation","सेशन रद्द करने का प्रस्ताव"],
    preview:["Propose disable preview","बंद करने का पूर्वावलोकन प्रस्ताव"],
    configEntry:["Granted demo configuration entry","अनुमत डेमो कॉन्फ़िगरेशन एंट्री"],
    configOnly:["Preview only: nothing is applied, published or routed.","केवल पूर्वावलोकन: कुछ भी लागू, प्रकाशित या रूट नहीं होगा।"],
    open:["Load proposal by ID (read only)","आईडी से प्रस्ताव खोलें (केवल पढ़ें)"],
    proposalId:["Proposal ID","प्रस्ताव आईडी"],
    review:["Review exact proposal","सटीक प्रस्ताव की समीक्षा"],
    details:["Proposal details","प्रस्ताव का विवरण"],
    status:["State","स्थिति"],
    action:["Action","कार्रवाई"],
    target:["Target","लक्ष्य"],
    expiry:["Expires (UTC)","समाप्ति (UTC)"],
    sessionExpiry:["Session expiry (UTC)","सेशन समाप्ति (UTC)"],
    revision:["Bound revision","बद्ध संशोधन"],
    digest:["Operation SHA-256 digest","कार्रवाई SHA-256 डाइजेस्ट"],
    effect:["Exact effect","सटीक प्रभाव"],
    revokeEffect:["Revoke current installation token. Already reserved calls may finish.","वर्तमान इंस्टॉलेशन टोकन रद्द होगा। पहले सुरक्षित कॉल पूरी हो सकती हैं।"],
    previewEffect:["Calculate preview only; no configuration apply.","केवल पूर्वावलोकन की गणना; कॉन्फ़िगरेशन लागू नहीं होगा।"],
    base:["Base reference","मूल संदर्भ"],
    candidate:["Candidate reference","प्रस्तावित संदर्भ"],
    rollback:["Rollback reference","वापसी संदर्भ"],
    change:["Exact change","सटीक बदलाव"],
    disable:["Disable entry","एंट्री बंद करें"],
    enabled:["Enabled","चालू"],
    disabled:["Disabled","बंद"],
    unsupportedReview:["Review is unavailable or no longer matches the current state; no approval or execution is offered.","समीक्षा उपलब्ध नहीं या वर्तमान स्थिति से नहीं मिलती; स्वीकृति या निष्पादन उपलब्ध नहीं है।"],
    stepup:["Confirm operator identity","ऑपरेटर पहचान की पुष्टि"],
    secret:["Re-enter operator secret","ऑपरेटर सीक्रेट फिर दर्ज करें"],
    checkIdentity:["Verify password","पासवर्ड सत्यापित करें"],
    stepupHelp:["Verify your identity, then make a separate decision. Verification does not approve or execute.","पहचान सत्यापित करें, फिर अलग निर्णय लें। सत्यापन स्वीकृति या निष्पादन नहीं करता।"],
    stepupReady:["Identity verified. Make a separate decision.","पहचान सत्यापित। अलग निर्णय लें।"],
    approve:["Approve exact proposal","सटीक प्रस्ताव स्वीकार करें"],
    deny:["Deny proposal","प्रस्ताव अस्वीकार करें"],
    execute:["Execute this approved operation","स्वीकृत कार्रवाई निष्पादित करें"],
    executeHelp:["Execution is a separate explicit action. No automatic execution or retry.","निष्पादन अलग स्पष्ट कार्रवाई है। स्वतः निष्पादन या पुनः प्रयास नहीं।"],
    refresh:["Refresh proposal state (read only)","प्रस्ताव की स्थिति ताज़ा करें (केवल पढ़ें)"],
    audit:["Load scoped Agent audit","अनुमत एजेंट ऑडिट खोलें"],
    auditTitle:["Agent audit","एजेंट ऑडिट"],
    actor:["Actor","कर्ता"],
    when:["Time (UTC)","समय (UTC)"],
    emptyAudit:["No Agent audit events.","एजेंट ऑडिट इवेंट नहीं हैं।"],
    inspected:["Inspected","स्थिति देखी"],
    proposed:["Proposed","प्रस्तावित"],
    pending:["Pending review","समीक्षा बाकी"],
    approved:["Approved, not yet executed","स्वीकृत, अभी निष्पादित नहीं"],
    denied:["Denied (terminal)","अस्वीकृत (अंतिम)"],
    executed:["Executed (terminal)","निष्पादित (अंतिम)"],
    stale:["Stale (terminal)","अमान्य पुराना प्रस्ताव (अंतिम)"],
    active:["Active","सक्रिय"],
    expired:["Expired","समाप्त"],
    result:["Verified result","सत्यापित परिणाम"],
    refreshed:["Current state loaded.","वर्तमान स्थिति लोड हुई।"],
    proposalReady:["Proposal created. Review and decide; nothing has executed.","प्रस्ताव बना है। समीक्षा और निर्णय करें; कुछ भी निष्पादित नहीं हुआ।"],
    reviewReady:["Review loaded. Check the exact target, effect, expiry and digest.","समीक्षा लोड हुई। सटीक लक्ष्य, प्रभाव, समाप्ति और डाइजेस्ट जाँचें।"],
    uncertainty:["Action outcome is not confirmed. Refresh the proposal state before any further action. No retry was sent.","कार्रवाई का परिणाम पुष्ट नहीं है। अगली कार्रवाई से पहले प्रस्ताव की स्थिति ताज़ा करें। पुनः प्रयास नहीं भेजा गया।"],
    reauth_required:["Explicit recent password verification required.","हाल में स्पष्ट पासवर्ड सत्यापन ज़रूरी है।"],
    reauth_failed:["Password verification failed.","पासवर्ड सत्यापन असफल।"],
    forbidden:["This operation is not permitted.","इस कार्रवाई की अनुमति नहीं है।"],
    agent_unavailable:["Agent is unavailable; ask the staging operator to check grants.","एजेंट उपलब्ध नहीं; स्टेजिंग ऑपरेटर से अनुमति जाँचने को कहें।"],
    unavailable:["Agent is unavailable.","एजेंट उपलब्ध नहीं है।"],
    limit_reached:["Request limit reached; wait before trying another action.","अनुरोध सीमा पूरी; अगली कार्रवाई से पहले प्रतीक्षा करें।"],
    not_found:["Proposal or target not found in your scope.","आपके दायरे में प्रस्ताव या लक्ष्य नहीं मिला।"],
    invalid_request:["Invalid structured request.","अमान्य संरचित अनुरोध।"],
    proposal_conflict:["Proposal no longer matches the required state. Refresh it.","प्रस्ताव आवश्यक स्थिति से नहीं मिलता। इसे ताज़ा करें।"],
    unknown:["Unable to complete this request.","यह अनुरोध पूरा नहीं हो सका।"],
    noAction:["No changes made.","कोई बदलाव नहीं किया गया।"]
  };
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
  const sha = /^[a-f0-9]{64}$/;
  const stableId=/^[a-z0-9][a-z0-9._-]{0,63}$/;
  const toolNames = new Set(["session.inspect","session.revoke","config.preview"]);
  const terminal = new Set(["executed","denied","stale"]);
  const el=(tag,text,cls)=>{
    const n=document.createElement(tag);
    if(text!==undefined && text!==null)n.textContent=String(text);
    if(cls)n.className=cls;
    return n;
  };
  function t(key) {
    const pair=Object.prototype.hasOwnProperty.call(catalog,key)?catalog[key]:catalog.unknown;
    return pair[window.PhoneiAdminI18n.getPreferences().language==="hi"?1:0];
  }
  function timestamp(epoch) {
    if (!Number.isSafeInteger(epoch) || epoch<0 || epoch>4102444800) return t("unknown");
    return new Date(epoch*1000).toISOString().replace("T"," ").replace(".000Z"," UTC");
  }
  function validRef(ref) {return !!ref&&Number.isSafeInteger(ref.revision)&&ref.revision>0&&sha.test(ref.sha256);}
  function actionName(action){return t(action==="session.revoke"?"revoke":action==="config.preview"?"preview":action==="session.inspect"?"inspect":"unknown");}
  function reviewable(p) {
    if(!p||!uuid.test(p.proposal_id)||!sha.test(p.payload_sha256)||!p.review||!["pending","approved"].includes(p.state)||
      !Number.isSafeInteger(p.expected_revision)||p.expected_revision<=0||!Number.isSafeInteger(p.expires_at))return false;
    if(p.action==="session.revoke")return uuid.test(p.target_id)&&p.review.installation_id===p.target_id&&
      Number.isSafeInteger(p.review.expires_at)&&p.review.effect==="revoke_current_installation_token";
    if(p.action==="config.preview") {
      const r=p.review;
      return p.target_id==="default-pool"&&r.effect==="preview_only_no_apply"&&validRef(r.base)&&validRef(r.candidate)&&
        validRef(r.rollback_reference)&&Array.isArray(r.changes)&&r.changes.length===1&&
        stableId.test(r.changes[0].entry_id)&&r.changes[0].field==="enabled"&&r.changes[0].before===true&&r.changes[0].after===false;
    }
    return false;
  }
  function cleanCapabilities(cap) {
    if(!cap||cap.planner!=="deterministic-demo"||cap.live_llm!==false||!stableId.test(cap.tenant_id))return null;
    const ids=Array.isArray(cap.allowed_installation_ids)?cap.allowed_installation_ids.filter(v=>uuid.test(v)):[];
    let tools=Array.isArray(cap.tools)?cap.tools.filter(v=>toolNames.has(v)):[];
    if(!ids.length)tools=tools.filter(v=>!v.startsWith("session."));
    const c=cap.config_preview;
    const preview=tools.includes("config.preview")&&Array.isArray(cap.allowed_config_ids)&&cap.allowed_config_ids.includes("default-pool")&&
      c&&Array.isArray(c.entry_ids)&&c.entry_ids.length&&c.entry_ids.every(v=>stableId.test(v))&&
      c.fields&&c.fields.length===1&&c.fields[0]==="enabled"&&validRef({revision:c.base_revision,sha256:c.base_sha256})&&
      validRef(c.rollback_reference) ? c : null;
    if(!preview)tools=tools.filter(v=>v!=="config.preview");
    return {tenant_id:cap.tenant_id,tools,ids,preview,audit:cap.audit_available===true};
  }

  function create({root,api,stepUp}) {
    let cap=null, proposal=null, inspected=null, events=null, reviewed=false, stepupUntil=0,
      busy=false, uncertain=false, message=null, serial=0, target="",entry="",lookup="";
    const available=()=>!!cap&&(cap.tools.length>0||cap.audit);
    const has=tool=>!!cap&&cap.tools.includes(tool);
    const clear=()=>{
      serial++; cap=null; proposal=null; inspected=null; events=null; reviewed=false; stepupUntil=0;
      busy=false;uncertain=false;message=null;target="";entry="";lookup="";
      root.replaceChildren();
    };
    async function discover() {
      const token=serial;
      try {
        const data=cleanCapabilities(await api("capabilities",{}));
        if(token!==serial)return;
        cap=data;
        if(cap){target=cap.ids[0]||"";entry=cap.preview?cap.preview.entry_ids[0]:"";}
      }catch(_){if(token===serial)cap=null;}
    }
    function field(parent,key,value,identifier=false) {
      parent.append(el("dt",t(key)),el("dd",value,identifier?"identifier":null));
    }
    function referenceValue(ref) {return validRef(ref)?String(ref.revision)+" / "+ref.sha256:t("unknown");}
    function button(parent,id,key,onClick,cls="secondary",disabled=false) {
      const b=el("button",t(key),cls);b.type="button";b.id=id;b.disabled=busy||disabled;b.addEventListener("click",onClick);parent.append(b);return b;
    }
    function select(parent,id,key,values,selected,set) {
      const label=el("label",t(key));label.htmlFor=id;
      const s=el("select");s.id=id;s.disabled=busy;
      for(const v of values){const o=el("option",v);o.value=v;s.append(o);}
      s.value=values.includes(selected)?selected:values[0]||"";
      s.addEventListener("change",()=>set(s.value));parent.append(label,s);
    }
    function card(title) {const box=el("section",null,"card agent-card");box.append(el("h2",t(title)));return box;}
    function setProposal(p,fromReview=false) {
      if(!p||!uuid.test(p.proposal_id)||!sha.test(p.payload_sha256)||!["pending","approved","denied","executed","stale"].includes(p.state))throw new Error("invalid_request");
      proposal=p;lookup=p.proposal_id;reviewed=fromReview&&reviewable(p);uncertain=false;
      // A different proposal always requires its own deliberate identity step-up in this UI.
      stepupUntil=0;
    }
    function render() {
      root.replaceChildren();
      root.append(el("p",t("intro"),"muted"));
      const status=el("p",message?t(message):"","message");status.id="agent-status";status.setAttribute("role","status");status.tabIndex=-1;
      status.hidden=!message;root.append(status);
      if(!available()){root.append(el("p",t("noAccess")));return;}
      const scope=el("p",t("scope")+": "+cap.tenant_id,"identifier");root.append(scope);
      const controls=el("section",null,"card agent-card");
      if(has("session.inspect")||has("session.revoke")){
        select(controls,"agent-installation","installation",cap.ids,target,v=>target=v);
        if(has("session.inspect"))button(controls,"agent-inspect","inspect",()=>run(async()=>{inspected=await api("inspect",{tenant_id:cap.tenant_id,installation_id:target});message="refreshed";}));
        if(has("session.revoke"))button(controls,"agent-propose-revoke","revoke",()=>run(async()=>{setProposal(await api("propose",{action:"session.revoke",tenant_id:cap.tenant_id,target_id:target,arguments:{}}));message="proposalReady";},true));
      }
      if(has("config.preview")&&cap.preview){
        controls.append(el("p",t("configOnly"),"muted"));
        select(controls,"agent-config-entry","configEntry",cap.preview.entry_ids,entry,v=>entry=v);
        button(controls,"agent-propose-preview","preview",()=>run(async()=>{
          const c=cap.preview;
          const args={schema_version:1,proposal_id:crypto.randomUUID(),expected_revision:c.base_revision,expected_sha256:c.base_sha256,rollback_reference:c.rollback_reference,operations:[{entry_id:entry,changes:{enabled:false}}]};
          setProposal(await api("propose",{action:"config.preview",tenant_id:cap.tenant_id,target_id:"default-pool",arguments:args}));message="proposalReady";
        },true));
      }
      if(has("session.revoke")||has("config.preview")){
        const label=el("label",t("proposalId"));label.htmlFor="agent-proposal-id";
        const id=el("input");id.id="agent-proposal-id";id.type="text";id.maxLength=36;id.autocomplete="off";id.spellcheck=false;id.value=lookup;id.disabled=busy;
        id.addEventListener("input",()=>{lookup=id.value;open.disabled=busy||!uuid.test(lookup);});
        controls.append(label,id);
        const open=button(controls,"agent-open","open",()=>run(async()=>{setProposal(await api("view",{proposal_id:lookup}));message="refreshed";}),"secondary",!uuid.test(lookup));
      }
      if(has("session.inspect")||has("session.revoke")||has("config.preview"))root.append(controls);
      if(inspected){
        const result=card("result"),dl=el("dl");
        field(dl,"installation",inspected.installation_id,true);field(dl,"status",t(inspected.active===true?"active":"expired"));
        field(dl,"sessionExpiry",timestamp(inspected.expires_at));result.append(dl);root.append(result);
      }
      if(proposal){
        const p=proposal,box=card("details"),dl=el("dl");
        field(dl,"proposalId",p.proposal_id,true);field(dl,"status",t(p.state));field(dl,"action",actionName(p.action));
        field(dl,"target",p.target_id,true);field(dl,"revision",p.expected_revision,true);field(dl,"digest",p.payload_sha256,true);
        field(dl,"expiry",timestamp(p.expires_at));box.append(dl);
        if(reviewable(p)){
          const r=p.review, review=el("dl");
          field(review,"effect",t(p.action==="session.revoke"?"revokeEffect":"previewEffect"));
          if(p.action==="session.revoke")field(review,"sessionExpiry",timestamp(r.expires_at));
          else {
            field(review,"base",referenceValue(r.base),true);field(review,"candidate",referenceValue(r.candidate),true);
            field(review,"rollback",referenceValue(r.rollback_reference),true);
            field(review,"change",r.changes[0].entry_id+" / "+t("disable")+" / "+t("enabled")+" → "+t("disabled"),true);
          }
          box.append(review);
        } else if(p.state==="executed" && p.result && p.result.effect === (p.action==="session.revoke"?"revoke_current_installation_token":"preview_only_no_apply")) {
          const result=el("dl");field(result,"result",t(p.action==="session.revoke"?"revokeEffect":"previewEffect"));box.append(result);
        } else if(!terminal.has(p.state))box.append(el("p",t("unsupportedReview"),"muted"));
        button(box,"agent-refresh-proposal","refresh",()=>run(async()=>{setProposal(await api("view",{proposal_id:p.proposal_id}));message="refreshed";}));
        if(!uncertain&&!terminal.has(p.state)&&reviewable(p)){
          button(box,"agent-review","review",()=>run(async()=>{
            const r=await api("review",{proposal_id:p.proposal_id});
            setProposal(r,true);message=reviewed?"reviewReady":"unsupportedReview";
          }));
          if(reviewed){
            const fresh=Date.now()<stepupUntil;
            if(!fresh) {
              box.append(el("p",t("stepupHelp"),"muted"));
              const label=el("label",t("secret"));label.htmlFor="agent-stepup-secret";
              const pw=el("input");pw.id="agent-stepup-secret";pw.type="password";pw.maxLength=64;pw.autocomplete="current-password";pw.disabled=busy;
              box.append(label,pw);
              const verify=button(box,"agent-stepup","checkIdentity",()=>{
                const password=pw.value;pw.value="";
                run(async()=>{await stepUp(password);stepupUntil=Date.now()+295000;message="stepupReady";});
              },"secondary",true);
              pw.addEventListener("input",()=>verify.disabled=busy||!pw.value);
            }
            if(p.state==="pending"){
              button(box,"agent-deny","deny",()=>decision("deny"),"secondary");
              button(box,"agent-approve","approve",()=>decision("approve"),"primary",!fresh);
            } else if(p.state==="approved") {
              box.append(el("p",t("executeHelp"),"muted"));
              button(box,"agent-execute","execute",()=>execute(),"destructive",!fresh);
            }
          }
        }
        root.append(box);
      }
      if(cap.audit){
        const box=card("auditTitle");button(box,"agent-audit","audit",()=>run(async()=>{events=(await api("audit",{tenant_id:cap.tenant_id})).events;message="refreshed";}));
        if(Array.isArray(events)){
          if(!events.length)box.append(el("p",t("emptyAudit")));
          const list=el("ul",null,"record-list");
          for(const event of events){
            const li=el("li",null,"record"),dl=el("dl");
            li.append(el("h3",t(event.event)));
            field(dl,"when",timestamp(event.at));field(dl,"actor",event.actor_id,true);field(dl,"action",actionName(event.action));field(dl,"target",event.target_id,true);
            if(event.proposal_id)field(dl,"proposalId",event.proposal_id,true);
            field(dl,"digest",event.payload_sha256,true);li.append(dl);list.append(li);
          }box.append(list);
        }root.append(box);
      }
    }
    async function run(work,mutating=false){
      if(busy)return;
      const token=serial;
      busy=true;message=null;render();
      try{await work();}
      catch(error){
        if(token!==serial)return;
        const code=error&&error.code||error&&error.message;
        if(code==="reauth_required"||code==="reauth_failed"){stepupUntil=0;message=code;}
        else if(code==="agent_unavailable"){cap=null;proposal=null;inspected=null;events=null;reviewed=false;stepupUntil=0;uncertain=true;message=code;}
        else if(mutating){uncertain=true;reviewed=false;stepupUntil=0;message="uncertainty";}
        else message=Object.prototype.hasOwnProperty.call(catalog,code)?code:"unknown";
      }finally{
        if(token!==serial)return;
        busy=false;render();const status=document.getElementById("agent-status");
        if(status&&!status.hidden)status.focus();
      }
    }
    function mergeResult(result,original){
      if(!result||result.proposal_id!==original.proposal_id||!["approved","denied","executed","stale"].includes(result.state))throw new Error("invalid_request");
      proposal={...original,state:result.state,result:result.result};
      if(terminal.has(result.state)){reviewed=false;stepupUntil=0;}
      message=result.state;
    }
    function decision(value){
      const p=proposal;
      if(!p||p.state!=="pending"||!reviewed||uncertain||!reviewable(p)||(value==="approve"&&Date.now()>=stepupUntil))return;
      run(async()=>mergeResult(await api("decision",{proposal_id:p.proposal_id,decision:value,payload_sha256:p.payload_sha256}),p),true);
    }
    function execute(){
      const p=proposal;
      if(!p||p.state!=="approved"||!reviewed||uncertain||!reviewable(p)||Date.now()>=stepupUntil)return;
      run(async()=>mergeResult(await api("execute",{proposal_id:p.proposal_id,payload_sha256:p.payload_sha256}),p),true);
    }
    async function refresh(){
      if(busy)return;
      const p=proposal,token=serial;
      busy=true;proposal=null;reviewed=false;stepupUntil=0;inspected=null;events=null;render();
      await discover();
      if(token!==serial)return;
      busy=false;
      if(!available()){proposal=null;reviewed=false;inspected=null;events=null;stepupUntil=0;message="noAccess";render();return;}
      if(p)await run(async()=>{setProposal(await api("view",{proposal_id:p.proposal_id}));message="refreshed";});
      else render();
    }
    return {available,clear,discover,refresh,render,t};
  }
  window.PhoneiAdminAgent=Object.freeze({create});
})();
