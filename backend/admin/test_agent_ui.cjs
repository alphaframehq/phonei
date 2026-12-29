// Fast deterministic DOM-contract smoke; real HTTP + browser tests are separate.
const {test}=require("node:test");
const assert=require("node:assert/strict");
const fs=require("node:fs");
const vm=require("node:vm");
const path=require("node:path");
const {randomUUID}=require("node:crypto");
const SOURCE=fs.readFileSync(path.join(__dirname,"static","agent.js"),"utf8");
const one="00000000-0000-4000-8000-000000000001";
const pid="00000000-0000-4000-8000-000000000002";
const digest="a".repeat(64);
function fixture({tools=["session.inspect","session.revoke"],audit=true}={}) {
  class Node {
    constructor(tag){this.tag=tag;this.children=[];this.events={};this.attrs={};this.textContent="";this.value="";this.disabled=false;}
    append(...items){this.children.push(...items);}
    replaceChildren(...items){this.children=items;}
    setAttribute(k,v){this.attrs[k]=v;}
    addEventListener(k,f){this.events[k]=f;}
    focus(){}
    fire(k){if(k==="click"&&this.disabled)throw new Error("disabled click");this.events[k]?.({target:this});}
  }
  const root=new Node("section");
  function find(id,node=root){
    if(node.id===id)return node;
    for(const child of node.children){const result=find(id,child);if(result)return result;}
    return null;
  }
  const calls=[];let state="pending",step=false,locale="en";
  const proposal=()=>({proposal_id:pid,state,action:"session.revoke",tenant_id:"staging",target_id:one,
    expected_revision:1,payload_sha256:digest,expires_at:2000000000,review:{installation_id:one,expires_at:2000000000,effect:"revoke_current_installation_token"}});
  const sandbox={document:{createElement:tag=>new Node(tag),getElementById:id=>find(id)},
    window:{PhoneiAdminI18n:{getPreferences:()=>({language:locale})}},crypto:{randomUUID},Date};
  vm.runInNewContext(SOURCE,sandbox);
  const agent=sandbox.window.PhoneiAdminAgent.create({root,stepUp:async secret=>{assert.equal(secret,"synthetic");step=true;},
    api:async(route,body)=>{
      calls.push({route,body});
      if(route==="capabilities")return {planner:"deterministic-demo",live_llm:false,tenant_id:"staging",tools,
        allowed_installation_ids:[one],allowed_config_ids:[],audit_available:audit};
      if(route==="inspect")return {installation_id:one,active:true,expires_at:2000000000};
      if(route==="propose"){state="pending";return proposal();}
      if(route==="review"||route==="view")return proposal();
      if(route==="decision"){assert.equal(body.payload_sha256,digest);assert.equal(body.proposal_id,pid);
        if(body.decision==="approve"){assert.equal(step,true);state="approved";}else state="denied";return {proposal_id:pid,state};}
      if(route==="execute"){assert.equal(state,"approved");assert.equal(step,true);assert.equal(body.payload_sha256,digest);
        state="executed";return {proposal_id:pid,state,result:{effect:"revoke_current_installation_token"}};}
      if(route==="audit")return {events:[]};
      throw new Error("Unexpected route");
    }});
  const click=async id=>{const n=find(id);assert.ok(n,id);n.fire("click");await new Promise(resolve=>setImmediate(resolve));};
  return {agent,root,find,calls,click,setLocale:v=>{locale=v;}};
}
test("Agent control module requires explicit review, password, separate approval and execution",async()=>{
  const f=fixture();
  await f.agent.discover();f.agent.render();assert.equal(f.agent.available(),true);
  await f.click("agent-inspect");await f.click("agent-propose-revoke");
  assert.equal(f.find("agent-approve"),null);await f.click("agent-review");
  assert.equal(f.find("agent-approve").disabled,true);
  const pw=f.find("agent-stepup-secret");pw.value="synthetic";pw.fire("input");
  await f.click("agent-stepup");assert.equal(f.find("agent-approve").disabled,false);
  await f.click("agent-approve");assert.ok(f.find("agent-execute"));
  assert.equal(f.calls.filter(x=>x.route==="execute").length,0);
  await f.click("agent-execute");assert.equal(f.find("agent-execute"),null);
  assert.equal(f.calls.filter(x=>x.route==="execute").length,1);
  await f.click("agent-audit");f.agent.clear();assert.equal(f.root.children.length,0);
});
test("Agent capability-gated support view and two languages",async()=>{
  const f=fixture({tools:["session.inspect"],audit:false});
  await f.agent.discover();f.agent.render();
  assert.ok(f.find("agent-inspect"));assert.equal(f.find("agent-propose-revoke"),null);
  assert.equal(f.find("agent-propose-preview"),null);assert.equal(f.find("agent-audit"),null);
  f.setLocale("hi");f.agent.render();assert.equal(f.agent.t("title"),"एडमिन एजेंट");
  assert.equal(f.find("agent-inspect").textContent,"अनुमत इंस्टॉलेशन की स्थिति देखें");
});
