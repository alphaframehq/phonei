/* Deterministic DOM fixture for real app.js; no network, actual browser acceptance remains separate. */
const test=require("node:test"),assert=require("node:assert/strict"),fs=require("node:fs"),path=require("node:path"),vm=require("node:vm");
const source=fs.readFileSync(path.join(__dirname,"static","app.js"),"utf8");
const IDS=["notice","login-panel","dashboard","dashboard-heading","actor","nav-overview","nav-installations","nav-audit","nav-agent","refresh-button",
  "view-overview","view-installations","view-audit","view-agent","overview-content","install-guidance","installation-list","audit-list",
  "prev-button","next-button","operator","password","login-form","login-button","logout-button","revoke-dialog","revoke-impact",
  "revoke-cancel","revoke-confirm","reauth-fields","revoke-password","revoke-auth-error","admin-language","admin-theme","admin-density","admin-preferences-reset"];
function deferred(){let resolve;const promise=new Promise(r=>resolve=r);return{promise,resolve};}
function fixture(deferDialogClose=false){
  const closeTasks=[];
  const document={events:{},nodes:{},activeElement:null};
  class Element {
    constructor(tag,id){this.tag=tag;this.id=id;this.children=[];this.attributes={};this.dataset={};this.events={};this.hidden=false;this._disabled=false;this.value="";this.ownText="";this.open=false;}
    get disabled(){return this._disabled;}
    set disabled(value){this._disabled=!!value;if(value&&document.activeElement===this)document.activeElement=document.body;}
    get textContent(){return this.ownText+this.children.map(c=>c.textContent).join("");}
    set textContent(s){this.ownText=String(s??"");this.replaceChildren();}
    append(...children){for(const child of children){this.children.push(child);child.parent=this;}}
    replaceChildren(...children){if(this.contains(document.activeElement)&&document.activeElement!==this)document.activeElement=document.body;this.children=[];this.append(...children);}
    contains(el){return !!el&&(el===this||this.children.some(c=>c.contains(el)));}
    setAttribute(name,value){this.attributes[name]=String(value);}removeAttribute(name){delete this.attributes[name];}
    getAttribute(name){return this.attributes[name]??null;}
    querySelectorAll(selector){return this.children.flatMap(c=>[(selector==="button[data-installation-id]"&&c.tag==="button"&&c.dataset.installationId?c:null),...c.querySelectorAll(selector)]).filter(Boolean);}
    addEventListener(name,fn){(this.events[name]??=[]).push(fn);}
    trigger(name){return Promise.all((this.events[name]??[]).map(fn=>fn({preventDefault(){},target:this})));}
    focus(){if(!this.disabled)document.activeElement=this;}
    showModal(){this.opener=document.activeElement;this.open=true;}
    close(){
      this.open=false;
      // Browser may restore prior focus before the queued close event.
      document.activeElement=this.opener||document.body;
      const fire=()=>this.trigger("close");
      if(deferDialogClose)closeTasks.push(fire);else queueMicrotask(fire);
    }
  }
  document.body=new Element("body","body");
  document.activeElement=document.body;
  for(const id of IDS){const tag=id.startsWith("nav-")||id.endsWith("-button")||id.startsWith("revoke-c")?"button":"div";document.nodes[id]=new Element(tag,id);}
  for(const view of ["overview","installations","audit","agent"])document.nodes["nav-"+view].dataset.view=view;
  document.getElementById=id=>document.nodes[id];
  document.createElement=tag=>new Element(tag);
  document.querySelectorAll=()=>["overview","installations","audit","agent"].map(v=>document.nodes["nav-"+v]);
  document.addEventListener=(name,fn)=>(document.events[name]??=[]).push(fn);
  const n=id=>document.nodes[id], requests=[], revokeTargets=[], handlers=new Map();
  let signed="", revoked=false, rotated=false, locale="en", currentPage=0;
  const response=(status,value)=>({ok:status>=200&&status<300,status,json:async()=>value});
  const overview={sessions:{active:1,expired:0,total:1,revoked_by_console:0},quota:{reserved_today:1,global_limit:10,install_limit:3,resets_at:"2026-01-01T00:00:00Z"},health:{database:"ready"},provider:{configured:true,source:"operator_reported",checked_at:null}};
  const records=id=>({items:[{installation_id:id,state:"active",expires_at:"2026-02-01T00:00:00Z",reserved_today:1,install_limit:3}],next_cursor:null});
  const I={t:(key,params)=>locale+":"+key+(params?.installation?":"+params.installation:""),getPreferences:()=>({language:locale}),apply(){},setLanguage(v){locale=v;for(const f of document.events["phonei:admin-language"]??[])f();},setTheme(){},setDensity(){},resetPreferences(){}};
  const agent={clear(){},available:()=>false,t:x=>x,render(){},discover:async()=>{}};
  const fetch=async(url,options)=>{
    const route=url.replace("/admin/api/v1","");
    requests.push([route,options.method]);
    if(route==="/installations/revoke"&&options.method==="POST")
      revokeTargets.push(JSON.parse(options.body).installation_id);
    const next=handlers.get(route);
    if(next?.length)return next.shift()(options);
    if(route==="/auth/session")return response(401,{error:"session_expired"});
    if(route==="/auth/challenge")return response(200,{csrf:"synthetic"});
    if(route==="/auth/login"){signed=JSON.parse(options.body).operator;return response(200,{csrf:"synthetic",operator:{id:signed,role: signed==="owner"?"owner":"support",scopes:signed==="owner"?["installations","audit","revoke"]:["installations"]}});}
    if(route==="/auth/logout"){signed="";return response(200,{});}
    if(route==="/auth/reauth"){
      assert.equal(JSON.parse(options.body).password,"synthetic-only");
      assert.equal(options.headers["X-CSRF-Token"],"synthetic");
      rotated=true;
      return response(200,{csrf:"synthetic-rotated",operator:{id:signed,role:"owner",scopes:["installations","audit","revoke"]}});
    }
    if(route==="/overview")return response(200,overview);
    if(route==="/audit")return response(200,{events:[]});
    if(route==="/installations")return response(200,revoked?{items:[],next_cursor:null}:records(signed+"-installation"));
    if(route==="/installations/revoke"){
      if(rotated)assert.equal(options.headers["X-CSRF-Token"],"synthetic-rotated");
      revoked=true;return response(200,{});
    }
    throw Error("unexpected test route");
  };
  const context=vm.createContext({document,window:{PhoneiAdminI18n:I,PhoneiAdminAgent:{create:()=>agent}},fetch,Intl,Date,Set,Array,Error,Number,encodeURIComponent,queueMicrotask});
  vm.runInContext(source,context);
  const tick=()=>new Promise(r=>setImmediate(r));
  const login=async id=>{n("operator").value=id;n("password").value="synthetic-only";await n("login-form").trigger("submit");await tick();};
  const hold=route=>{
    const waiter=deferred();const queue=handlers.get(route)??[];queue.push(()=>waiter.promise);handlers.set(route,queue);
    return{ok:value=>waiter.resolve(response(200,value)),error:(status,code="session_expired")=>waiter.resolve(response(status,{error:code}))};
  };
  const click=async id=>{n(id).focus();await n(id).trigger("click");await tick();};
  return{n,document,login,click,tick,hold,records,I,requests,revokeTargets,respond:response,
    flushClose:async()=>{assert.ok(closeTasks.length);await closeTasks.shift()();}};
}
test("stale owner result and stale unauthorized read cannot overwrite replacement actor or view",async()=>{
  const f=fixture();await f.tick();await f.login("owner");
  const held=f.hold("/installations");
  const old=f.n("nav-installations").trigger("click");
  await f.tick();
  const busy=f.n("view-installations").getAttribute("aria-busy");
  const initialText=f.n("installation-list").textContent,initialNextDisabled=f.n("next-button").disabled;
  await f.click("logout-button");await f.login("support");await f.click("nav-installations");
  assert.match(f.n("installation-list").textContent,/support-installation/);
  held.ok(f.records("old-owner-only-fixture"));await old;await f.tick();
  assert.match(f.n("installation-list").textContent,/support-installation/);
  assert.doesNotMatch(f.n("installation-list").textContent,/old-owner-only-fixture/);
  assert.equal(busy,"true");assert.match(initialText,/loading/);assert.equal(initialNextDisabled,true);
});
test("late unauthorized GET cannot sign out current view",async()=>{
  const g=fixture();await g.tick();await g.login("owner");
  const stale=g.hold("/installations");const earlier=g.n("nav-installations").trigger("click");await g.tick();
  await g.click("nav-audit");stale.error(401);await earlier;await g.tick();
  assert.equal(g.n("dashboard").hidden,false);
  assert.equal(g.n("view-audit").hidden,false);
  assert.equal(g.n("view-audit").getAttribute("aria-busy"),"false");
});
test("keyboard focus survives refresh, locale list rerender, cancel and completed revoke",async()=>{
  const f=fixture();await f.tick();await f.login("owner");await f.click("nav-installations");
  await f.click("refresh-button");assert.equal(f.document.activeElement,f.n("refresh-button"));
  let action=f.n("installation-list").querySelectorAll("button[data-installation-id]")[0];
  action.focus();f.I.setLanguage("hi");
  action=f.n("installation-list").querySelectorAll("button[data-installation-id]")[0];
  assert.equal(f.document.activeElement,action);assert.match(action.getAttribute("aria-label"),/^hi:/);
  await action.trigger("click");assert.equal(f.document.activeElement,f.n("revoke-cancel"));
  await f.n("revoke-cancel").trigger("click");await f.tick();
  assert.equal(f.document.activeElement,action);
  await action.trigger("click");await f.n("revoke-confirm").trigger("click");await f.tick();
  assert.equal(f.document.activeElement,f.n("dashboard-heading"));
  assert.match(f.n("notice").textContent,/revoke_success/);
  assert.match(f.n("installation-list").textContent,/no_installations/);
});
test("failed page leaves previous cursor and retry remains an explicit action",async()=>{
  const f=fixture();await f.tick();await f.login("owner");
  const initial=f.hold("/installations");const nav=f.n("nav-installations").trigger("click");await f.tick();
  const first=f.records("first");first.next_cursor="next-page";initial.ok(first);await nav;await f.tick();
  assert.equal(f.n("next-button").disabled,false);
  const page=f.hold("/installations?cursor=next-page");const attempt=f.n("next-button").trigger("click");await f.tick();
  assert.equal(f.n("next-button").disabled,true);
  page.error(503);await attempt;await f.tick();
  assert.match(f.n("installation-list").textContent,/first/);
  assert.equal(f.n("prev-button").disabled,true);
  assert.equal(f.n("next-button").disabled,false);
  const retry=f.hold("/installations?cursor=next-page");const explicit=f.n("next-button").trigger("click");await f.tick();
  retry.ok(f.records("second"));await explicit;await f.tick();
  assert.match(f.n("installation-list").textContent,/second/);
  assert.equal(f.n("prev-button").disabled,false);
});


test("queued close from previous modal cannot erase newly reopened review or step-up",async()=>{
  const f=fixture(true);await f.tick();await f.login("owner");await f.click("nav-installations");
  const opener=f.n("installation-list").querySelectorAll("button[data-installation-id]")[0];
  opener.focus();await opener.trigger("click");
  await f.n("revoke-cancel").trigger("click");
  assert.equal(f.document.activeElement,opener,"browser already restored native opener focus");
  await opener.trigger("click");
  assert.equal(f.n("revoke-dialog").open,true);
  await f.flushClose(); // old queued close event arrives AFTER next modal is open
  assert.equal(f.n("revoke-dialog").open,true);
  const afterOldClose=f.document.activeElement;
  const held=f.hold("/installations/revoke");
  const attempt=f.n("revoke-confirm").trigger("click");await f.tick();
  assert.equal(f.requests.filter(([route,method])=>route==="/installations/revoke"&&method==="POST").length,1,
    "newly reviewed target still submits exactly once");
  assert.equal(afterOldClose,f.n("revoke-cancel"),"stale close must not move focus outside current modal");
  held.error(403,"reauth_required");await attempt;await f.tick();
  assert.equal(f.n("reauth-fields").hidden,false);
  assert.equal(f.document.activeElement,f.n("revoke-password"));
  assert.equal(f.requests.filter(([route])=>route==="/auth/reauth").length,0,"no automatic step-up");
  f.n("revoke-password").value="synthetic-only";
  await f.n("revoke-confirm").trigger("click");await f.tick();await f.flushClose();
  assert.equal(f.requests.filter(([route])=>route==="/auth/reauth").length,1,"explicit password step-up only");
  assert.equal(f.requests.filter(([route,method])=>route==="/installations/revoke"&&method==="POST").length,2,
    "one explicit confirmation after authorized rotation");
  assert.equal(f.n("revoke-dialog").open,false);
  assert.equal(f.n("revoke-password").value,"");
  assert.equal(f.document.activeElement,f.n("dashboard-heading"));
  assert.match(f.n("notice").textContent,/revoke_success/);
});

test("late refresh after first revoke cannot clear a newer separately reviewed modal",async()=>{
  const f=fixture(true);await f.tick();await f.login("owner");
  const initial=f.hold("/installations");const nav=f.n("nav-installations").trigger("click");await f.tick();
  const list=f.records("fixture-first");list.items.push(f.records("fixture-second").items[0]);initial.ok(list);await nav;await f.tick();
  const [first,second]=f.n("installation-list").querySelectorAll("button[data-installation-id]");
  first.focus();await first.trigger("click");
  const read=f.hold("/installations");
  const prior=f.n("revoke-confirm").trigger("click");await f.tick();
  assert.equal(f.n("revoke-dialog").open,false);
  await f.flushClose();
  second.focus();await second.trigger("click");
  assert.equal(f.n("revoke-dialog").open,true);
  const confirmReady=!f.n("revoke-confirm").disabled;
  read.ok(f.records("fixture-second"));await prior;await f.tick();
  // The first operation has already been admitted/completed at the server.
  // It must not clear the second reviewed target or steal its modal focus.
  const afterPrior=f.document.activeElement;
  await f.n("revoke-confirm").trigger("click");await f.tick();
  assert.deepEqual(f.revokeTargets,["fixture-first","fixture-second"],"each explicit review owns its own target");
  assert.equal(afterPrior,f.n("revoke-cancel"),"old completion cannot steal new modal focus");
  assert.equal(confirmReady,true,"new modal controls ready despite prior pending refresh");
  await f.flushClose();
  assert.equal(f.document.activeElement,f.n("dashboard-heading"));
});
test("late reauthentication result cannot overwrite a replacement session or auto-submit stale revoke",async()=>{
  const f=fixture();await f.tick();await f.login("owner");await f.click("nav-installations");
  // A genuine pending read can observe the old session's revocation/expiry
  // while a distinct reauthentication request is in flight.
  const expired=f.hold("/installations");const read=f.n("refresh-button").trigger("click");await f.tick();
  const opener=f.n("installation-list").querySelectorAll("button[data-installation-id]")[0];
  opener.focus();await opener.trigger("click");
  const challenge=f.hold("/installations/revoke");const first=f.n("revoke-confirm").trigger("click");await f.tick();
  challenge.error(403,"reauth_required");await first;await f.tick();
  assert.equal(f.n("reauth-fields").hidden,false);
  const reauth=f.hold("/auth/reauth");f.n("revoke-password").value="synthetic-only";
  const late=f.n("revoke-confirm").trigger("click");await f.tick();
  expired.error(401);await read;await f.tick();
  assert.equal(f.n("login-panel").hidden,false);
  await f.login("support");await f.click("nav-installations");
  assert.equal(f.n("installation-list").querySelectorAll("button[data-installation-id]").length,0);
  reauth.ok({csrf:"synthetic-old-rotation",operator:{id:"owner",role:"owner",scopes:["installations","audit","revoke"]}});
  await late;await f.tick();
  assert.deepEqual(f.revokeTargets,["owner-installation"],"stale explicit step-up cannot send a second revoke");
  assert.equal(f.n("installation-list").querySelectorAll("button[data-installation-id]").length,0,"replacement support remains read-only");
  assert.match(f.n("installation-list").textContent,/support-installation/);
  assert.equal(f.n("login-panel").hidden,true);
  assert.equal(f.n("revoke-dialog").open,false);
  assert.equal(f.n("revoke-password").value,"");
});
