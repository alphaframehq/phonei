/* Deterministic DOM fixture for real app.js; no network, actual browser acceptance remains separate. */
const test=require("node:test"),assert=require("node:assert/strict"),fs=require("node:fs"),path=require("node:path"),vm=require("node:vm");
const source=fs.readFileSync(path.join(__dirname,"static","app.js"),"utf8");
const IDS=["notice","login-panel","dashboard","dashboard-heading","actor","nav-overview","nav-installations","nav-audit","nav-agent","refresh-button",
  "view-overview","view-installations","view-audit","view-agent","overview-content","install-guidance","installation-list","audit-list",
  "prev-button","next-button","operator","password","login-form","login-button","logout-button","revoke-dialog","revoke-impact",
  "revoke-cancel","revoke-confirm","reauth-fields","revoke-password","revoke-auth-error","admin-language","admin-theme","admin-density","admin-preferences-reset"];
function deferred(){let resolve;const promise=new Promise(r=>resolve=r);return{promise,resolve};}
function fixture(){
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
    showModal(){this.open=true;}
    close(){this.open=false;document.activeElement=document.body;queueMicrotask(()=>this.trigger("close"));}
  }
  document.body=new Element("body","body");
  document.activeElement=document.body;
  for(const id of IDS){const tag=id.startsWith("nav-")||id.endsWith("-button")||id.startsWith("revoke-c")?"button":"div";document.nodes[id]=new Element(tag,id);}
  for(const view of ["overview","installations","audit","agent"])document.nodes["nav-"+view].dataset.view=view;
  document.getElementById=id=>document.nodes[id];
  document.createElement=tag=>new Element(tag);
  document.querySelectorAll=()=>["overview","installations","audit","agent"].map(v=>document.nodes["nav-"+v]);
  document.addEventListener=(name,fn)=>(document.events[name]??=[]).push(fn);
  const n=id=>document.nodes[id], requests=[], handlers=new Map();
  let signed="", revoked=false, locale="en", currentPage=0;
  const response=(status,value)=>({ok:status>=200&&status<300,status,json:async()=>value});
  const overview={sessions:{active:1,expired:0,total:1,revoked_by_console:0},quota:{reserved_today:1,global_limit:10,install_limit:3,resets_at:"2026-01-01T00:00:00Z"},health:{database:"ready"},provider:{configured:true,source:"operator_reported",checked_at:null}};
  const records=id=>({items:[{installation_id:id,state:"active",expires_at:"2026-02-01T00:00:00Z",reserved_today:1,install_limit:3}],next_cursor:null});
  const I={t:(key,params)=>locale+":"+key+(params?.installation?":"+params.installation:""),getPreferences:()=>({language:locale}),apply(){},setLanguage(v){locale=v;for(const f of document.events["phonei:admin-language"]??[])f();},setTheme(){},setDensity(){},resetPreferences(){}};
  const agent={clear(){},available:()=>false,t:x=>x,render(){},discover:async()=>{}};
  const fetch=async(url,options)=>{
    const route=url.replace("/admin/api/v1","");
    requests.push([route,options.method]);
    const next=handlers.get(route);
    if(next?.length)return next.shift()(options);
    if(route==="/auth/session")return response(401,{error:"session_expired"});
    if(route==="/auth/challenge")return response(200,{csrf:"synthetic"});
    if(route==="/auth/login"){signed=JSON.parse(options.body).operator;return response(200,{csrf:"synthetic",operator:{id:signed,role: signed==="owner"?"owner":"support",scopes:signed==="owner"?["installations","audit","revoke"]:["installations"]}});}
    if(route==="/auth/logout"){signed="";return response(200,{});}
    if(route==="/overview")return response(200,overview);
    if(route==="/audit")return response(200,{events:[]});
    if(route==="/installations")return response(200,revoked?{items:[],next_cursor:null}:records(signed+"-installation"));
    if(route==="/installations/revoke"){revoked=true;return response(200,{});}
    throw Error("unexpected test route");
  };
  const context=vm.createContext({document,window:{PhoneiAdminI18n:I,PhoneiAdminAgent:{create:()=>agent}},fetch,Intl,Date,Set,Array,Error,Number,encodeURIComponent,queueMicrotask});
  vm.runInContext(source,context);
  const tick=()=>new Promise(r=>setImmediate(r));
  const login=async id=>{n("operator").value=id;n("password").value="synthetic-only";await n("login-form").trigger("submit");await tick();};
  const hold=route=>{
    const waiter=deferred();const queue=handlers.get(route)??[];queue.push(()=>waiter.promise);handlers.set(route,queue);
    return{ok:value=>waiter.resolve(response(200,value)),error:status=>waiter.resolve(response(status,{error:"session_expired"}))};
  };
  const click=async id=>{n(id).focus();await n(id).trigger("click");await tick();};
  return{n,document,login,click,tick,hold,records,I,requests,respond:response};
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

