"use strict";
const $ = s => document.querySelector(s);
const page = $("#page"), sheet = $("#sheet"), dialog = $("dialog");
const tabs = { home:"Streak Saver", friends:"Friends", settings:"Settings" };
const states = { active:"Active", fading:"Fading", restore:"Restorable" };
const sources = {sample:"Preview", file:"Local file", tiktok:"TikTok"};
const svgNS = "http://www.w3.org/2000/svg";
const media = matchMedia("(prefers-color-scheme: dark)");
let tab = "home", data, moduleReady, busy = false, appearance = "Dark", sort = "Longest first";
let requestId = 0, expiryTimer, expiresAt=0, dismissed=false;
let storage="unavailable";
const write = (path,body="",extra={})=>fetch(path,{method:"POST",headers:{"X-Streak-Saver":"1",...extra},body});
async function checkStorage(){
  // Checking for a saved login must not keep the launch page waiting on iOS.
  const controller=new AbortController();
  const timeout=setTimeout(()=>controller.abort(),2500);
  try{
    const response=await fetch("storage",{method:"POST",headers:{"X-Streak-Saver":"1"},signal:controller.signal});
    const result=await response.json();
    storage=response.ok ? result.state : "unavailable";
  }catch{storage="unavailable";}
  finally{clearTimeout(timeout);}
}
function el(tag, cls, ...kids) {
  const obj = document.createElement(tag);
  if(cls) obj.className = cls;
  obj.append(...kids);
  return obj;
}
function svg(tag, attrs = {}) {
  const node = document.createElementNS(svgNS, tag);
  for (const [key,value] of Object.entries(attrs)) node.setAttribute(key,value);
  return node;
}
function icon(name, cls="") {
  const obj = svg("svg", {"aria-hidden":"true", class:cls});
  obj.append(svg("use", {href:"#"+name}));
  return obj;
}
function btn(cls, click, ...kids) {
  const b = el("button",cls,...kids);
  b.onclick = click;
  return b;
}
function message(value="") {
  $("#notice").textContent = value;
  $("#notice").hidden = !value;
}
function heading(title, extra="") {
  return el("div","heading",el("h2","",title),extra);
}
const count = (n,word) => n+" "+word+(n===1?"":"s");
const date = t => new Date(t*1000).toLocaleString(undefined,{month:"short",day:"numeric",hour:"numeric",minute:"2-digit"});
const now = () => Math.floor(Date.now()/1000);
function avatar(f) {
  const initials = f.name.replace(/^@/,"").split(" ").map(v=>v[0]).slice(0,2).join("").toUpperCase();
  const a = el("span","avatar a"+f.color, f.named ? initials : icon("people"));
  a.setAttribute("aria-hidden","true");
  return a;
}
function fire(f) {
  const tier = [30,100,200,300].filter(limit=>f.days>=limit).length;
  const v = el("span","value "+(f.state==="active"?"fire"+tier:f.state),
    icon(f.state==="restore"?"undo":"fire"), String(f.days));
  v.setAttribute("aria-label",count(f.days,"day")+", "+states[f.state]);
  return v;
}
function friend(f) {
  const caption = f.state==="restore" ? "Restore by "+date(f.until)
    : (f.remaining==null?"Restores unknown":count(f.remaining,"restore")+" left");
  return btn("row person",()=>details(f), avatar(f),
    el("span","copy",el("strong","",f.name),el("small","",caption)),fire(f),icon("chevron","arrow"));
}
function openSheet(title,...content) {
  const name = el("h2","",title);
  name.id = "sheet-title";
  sheet.className = "";
  sheet.replaceChildren(name,...content);
  dialog.showModal();
}
function details(f) {
  const info = (key,v)=>el("div","row",el("span","sub",key),el("strong","",v));
  const items = [info("Status",states[f.state]),info("Streak",count(f.days,"day")),
    info("Restores left",f.remaining==null ? "Unknown" : String(f.remaining))];
  if(f.state==="restore") items.push(info("Restore by",date(f.until)));
  else {
    if(f.state==="active") items.push(info("Fades at",date(f.active)));
    items.push(info("Ends at",date(f.end)));
  }
  if(data.source!=="sample" && f.id) items.push(info("TikTok ID",f.id));
  openSheet(f.name,el("p","sub",data.source==="sample"?"Sample streak":"Private streak"),
    el("div","card",...items));
  sheet.className="detail";
  sheet.prepend(avatar(f));
  if(f.state==="restore") sheet.append(el("p","hint", data.source==="sample"
    ? "This is a sample. No restore will be used." : "Open this chat in TikTok to check if Restore is available."));
}
function chart(counts) {
  const n = data.rows.length;
  const ring = svg("svg",{viewBox:"0 0 128 128","aria-hidden":"true"});
  const base = { cx:64,cy:64,r:57,"stroke-width":11, pathLength:360 };
  ring.append(svg("circle",{...base,stroke:"var(--line)"}));
  let offset=0;
  const colors = {active:"var(--tint)",fading:"var(--grey)",restore:"var(--gold)"};
  for(const [state,total] of Object.entries(counts)){
    if(!total) continue;
    const angle = total/n*360;
    const gap = total===n?0:Math.min(16,angle*0.36);
    ring.append(svg("circle",{...base,stroke:colors[state],"stroke-dasharray":(angle-gap)+" 360",
      "stroke-dashoffset":-offset-gap/2, "stroke-linecap":angle<30?"butt":"round"}));
    offset+=angle;
  }
  return el("div","chart",ring,el("strong","",String(n)),el("span","",n===1?"Streak":"Streaks"));
}
function overview() {
  const totals = {}, legend = el("div","legend-list");
  for(const [key,label] of Object.entries(states)){
    totals[key]=data.rows.filter(f=>f.state===key).length;
    legend.append(el("div","legend",el("span","status",icon(key==="restore"?"undo":"fire",key),label),
      el("strong","",String(totals[key]))));
  }
  const reload = btn("refresh",()=>load(data.source,data.bytes),icon("reload"));
  reload.setAttribute("aria-label",data.source==="file"?"Recalculate from file":"Refresh streaks");
  reload.disabled=busy;
  const time = new Date(data.at*1000).toLocaleTimeString(undefined,{hour:"numeric",minute:"2-digit"});
  const footnote = (data.source==="sample"?"Sample data":data.source==="file"?"File checked":"Updated")+" · "+time;
  return el("section","card overview",el("div","hero",chart(totals),legend),el("div","foot",footnote,reload));
}
function home() {
  page.append(overview());
  const recover = data.rows.filter(f=>f.state==="restore");
  if(recover.length) {
    const one = recover.length===1;
    page.append(btn("card row restore-action",()=>one?details(recover[0]):show("friends"),
      el("span","avatar",icon("undo")),
      el("span","copy",el("strong","",one?"1 streak can be restored":recover.length+" streaks can be restored"),
        el("small","",one?recover[0].name+" · "+count(recover[0].days,"day"):"Review deadlines in Friends")),icon("chevron","arrow")));
  }
  const longest = data.rows.filter(f=>f.state!=="restore").slice(0,3);
  if(longest.length) page.append(heading("Longest streaks",
    btn("link",()=>show("friends"),"View all",icon("chevron"))),
    el("div","card",...longest.map(friend)));
}
function friends() {
  for(const [key,title] of Object.entries(states)){
    const people=data.rows.filter(f=>f.state===key);
    if(!people.length) continue;
    if(sort==="Name") people.sort((a,b)=>a.name.localeCompare(b.name));
    if(sort==="Ending first") people.sort((a,b)=>key==="restore"?a.until-b.until:a.end-b.end);
    page.append(heading(title,el("span","sub",String(people.length))),
      el("div","card",...people.map(friend)));
  }
}
function setting(symbol,label,action,value="") {
  return btn("row setting",action,icon(symbol),el("span","copy",label),
    el("span","checked",value),icon("chevron","arrow"));
}
function choose(symbol,title,values,selected,handle) {
  const select=el("select","",...values.map(v=>el("option","",v)));
  select.value=selected;
  select.onchange=()=>handle(select.value);
  return el("label","row setting",icon(symbol),el("span","copy",title),select,icon("chevron","arrow"));
}
function theme() {
  document.body.dataset.theme=appearance==="System"?(media.matches?"dark":"light"):appearance.toLowerCase();
}
media.addEventListener("change",theme);
function selectFile() {
  const input=$("#file-input");
  input.value="";
  input.click();
}
function welcome(){
  const saved=storage==="saved";
  const start = el("section","welcome",
    el("div","brand",icon("fire")),el("h1","","Streak Saver"),
    el("p","intro","See which TikTok streaks are active, fading, or eligible for a restore."),
    saved ? btn("primary",reconnect,"Reconnect to TikTok") : btn("primary",connect,"Import from TikTok"),
    btn("secondary",()=>load("sample"),icon("view"),"Explore sample streaks"),
    btn("link",selectFile,"Open a streak file",icon("chevron")));
  if(saved) start.append(btn("link muted",confirmForget,"Forget saved session"));
  if (busy) start.replaceChildren(el("div","brand",icon("fire")),el("p","intro","Reading streaks…"));
  return start;
}
function connect(){
  dialog.close();
  const field=el("input","secret");
  field.type="password";
  field.autocomplete="off";
  field.setAttribute("autocapitalize","off");
  field.setAttribute("autocorrect","off");
  field.spellcheck=false;
  field.maxLength=512;
  field.placeholder="Session ID";
  field.setAttribute("aria-label","TikTok session ID");
  const remember=el("input","toggle");
  remember.type="checkbox";
  remember.setAttribute("role","switch");
  const choice=storage==="available" ?
    el("div","save-option",
      el("label","row",el("span","copy","Remember on this iPhone"),remember),
      el("p","hint","Uses iOS Keychain. Other scripts in a-Shell may be able to access this session.")) :
    el("p","hint save-option",storage==="saved" ?
      "This import is temporary. Forget the saved session before saving a different one." :
      "Keychain is unavailable. This session will stay in memory only.");
  const submit=btn("primary",()=>{
    const value=field.value.trim();
    if(!value)return field.focus();
    field.value="";
    load("tiktok",null,value,remember.checked);
  },"Import streaks");
  field.onkeydown=e=>{if(e.key==="Enter")submit.click();};
  openSheet("Import from TikTok",
    el("p","hint","Enter only your own TikTok sessionid value. Keep it private like a password."),
    field,choice,submit,
    el("p","hint","Only TikTok receives your session for a read-only streak check. The connection closes after 15 minutes of inactivity."));
}
async function disconnect(){
  const response=await write("disconnect");
  if(!response.ok)throw Error("Couldn’t disconnect. Stop the command in a-Shell.");
  clearTimeout(expiryTimer);
  expiresAt=0;
}
async function leave(){
  ++requestId;
  dialog.close();
  message();
  try {await disconnect();}
  catch {message("Stop the command in a-Shell to end this session.");}
  data=null;
  busy=false;
  show("home");
}
function reconnect(){
  if(!busy)load("tiktok",null,null,false,true);
}
function confirmForget(){
  dialog.close();
  const confirm=btn("primary",async()=>{
    confirm.disabled=true;
    ++requestId;
    clearTimeout(expiryTimer);
    expiresAt=0;
    const response=await write("forget").catch(()=>null);
    dialog.close();
    data=null;
    busy=false;
    if(response?.ok){
      storage="available";
      message("Saved session removed from this iPhone.");
    }else{
      message("Couldn’t confirm removal. Reopen Streak Saver with the phone unlocked and try again.");
    }
    show("home");
  },"Forget session");
  openSheet("Forget saved session?",
    el("p","hint save-option","This removes Streak Saver’s Keychain entry and closes this connection. You’ll need to import again. Your TikTok app stays signed in."),confirm);
}
function dataOptions(){
  const card=el("div","card");
  if(data?.source==="tiktok") card.append(setting("exit","Disconnect TikTok",leave));
  else if(storage==="saved") card.append(setting("fire","Reconnect to TikTok",reconnect));
  else card.append(setting("fire","Import from TikTok",connect));
  if(storage==="saved")card.append(setting("close","Forget saved session",confirmForget));
  card.append(setting("file","Open streak file",selectFile,data?.source==="file"?"Selected":""),
    setting("view","Sample streaks",()=>load("sample"),data?.source==="sample"?"Selected":""));
  return card;
}
function sourceNote(){
  if(storage==="saved")return "Saved in iOS Keychain. Disconnecting or ending this session keeps the saved login. Choose Forget saved session to remove it.";
  return "Choose a TikTok streak response (.pb) on this device or explore with sample data. Files stay on this phone.";
}
function settings() {
  page.append(heading("Data source"),dataOptions(),el("p","hint",sourceNote()),
    heading("Display"),el("div","card",
      choose("contrast","Appearance",["Dark","Light","System"],appearance,v=>{appearance=v;theme();}),
      choose("people","Sort friends",["Longest first","Ending first","Name"],sort,v=>{sort=v;})),
    heading("About"),el("div","card",
      setting("view","How it works",()=>openSheet("How it works",
        el("p","hint","Streak Saver reads TikTok’s streak data on your device. A gray flame means a streak is fading. Times follow your phone’s clock."),
        el("p","hint","This version only reads streaks. It cannot send a message or use a restore."))),
      setting("exit","End session",quit)),
    el("p","hint","Ending the session closes the local server and clears this view."));
}
function show(next){
  tab=next;
  document.querySelectorAll("[data-tab]").forEach(b=>{
    if(b.dataset.tab===tab)b.setAttribute("aria-current","page");
    else b.removeAttribute("aria-current");
  });
  render();
  window.scrollTo(0,0);
}
function render(){
  $("#title").textContent=tabs[tab];
  $("#source").replaceChildren(icon(data?.source==="file"?"file":"view"),sources[data?.source]||"Source");
  page.replaceChildren();
  document.body.classList.toggle("first",!data);
  if(!data) return page.append(welcome());
  if(tab==="settings")return settings();
  if(data.skipped) page.append(el("p","hint",count(data.skipped,"chat")+" omitted because the records disagree."));
  if(!data.rows.length) {
    page.append(el("div","empty",el("h2","","No current streaks"),"No active, fading or restorable private streaks in this data."));
    if(data.source==="tiktok")page.append(btn("secondary",()=>{if(!busy)load("tiktok");},busy?"Refreshing…":"Refresh"));
    return;
  }
  if(tab==="friends") friends(); else home();
}
async function local(path, options={}) {
  const response=await fetch(path,{cache:"no-store",...options});
  if(!response.ok)throw Error("Couldn’t load this view. Reopen Streak Saver in a-Shell.");
  return response;
}
async function parse(bytes, at) {
  if(!moduleReady) moduleReady=local("reader.wasm").then(r=>r.arrayBuffer()).then(b=>WebAssembly.compile(b));
  let api;
  try { api=(await WebAssembly.instantiate(await moduleReady)).exports; }
  catch { moduleReady=null; throw Error("The Rust reader couldn’t start. Reopen Streak Saver in a-Shell."); }
  const offset=api.reserve(bytes.length);
  if(!offset)throw Error("Choose a nonempty streak file up to 4 MB.");
  new Uint8Array(api.memory.buffer,offset,bytes.length).set(bytes);
  const result=api.decode(at);
  const snapshot=JSON.parse(new TextDecoder().decode(new Uint8Array(api.memory.buffer,result,api.length())));
  if(snapshot.error==="identity")throw Error("These chats don’t identify one TikTok account.");
  if(snapshot.error)throw Error("This file doesn’t contain a readable streak list.");
  return snapshot;
}
async function resolveNames(view){
  const queue=view.rows.filter(f=>f.id && !f.named);
  async function worker(){
    while(queue.length && data===view && !dismissed){
      const f=queue.shift();
      try {
        const response=await write("name",f.id);
        if(!response.ok || data!==view)return;
        const result=await response.json();
        if(result.name && data===view){
          f.name=result.name; f.named=true;
          if(tab!=="settings" && !dialog.open) render();
        }
      } catch { return; } // A public name is optional. The ID stays visible.
    }
  }
  await Promise.all([worker(),worker()]);
}
async function load(source,bytes,session,remember=false,fromKeychain=false) {
  dialog.close();
  const id=++requestId;
  if(session || fromKeychain) data=null;
  busy=true;
  message();
  render();
  try {
    let names={}, ticket;
    if(source!=="tiktok" && data?.source==="tiktok"){
      await disconnect();
      data=null;
    }
    if(source==="tiktok"){
      const route=fromKeychain?"reconnect":session?"connect":"refresh";
      const response=await write(route,session||"",remember?{"X-Remember":"1"}:{});
      session=null;
      ticket=response.headers.get("X-Import-Ticket");
      if(!response.ok){
        const detail=await response.json().catch(()=>({}));
        throw Error(detail.error||"Couldn’t import streaks. Reopen Streak Saver.");
      }
      bytes=new Uint8Array(await response.arrayBuffer());
      clearTimeout(expiryTimer);
      expiresAt=Date.now()+15*60*1000;
      expiryTimer=setTimeout(()=>{if(data?.source==="tiktok")quit();},15*60*1000);
      if(data?.source==="tiktok")for(const f of data.rows)if(f.named)names[f.id]=f.name;
    }
    if(source==="sample"){
      const sample=await (await local("sample")).json();
      bytes=new Uint8Array(sample.bytes);
      names=sample.names;
    }
    const at=now();
    const snapshot=await parse(bytes,at);
    if(id!==requestId)return;
    if(remember){
      const saved=ticket && await write("remember",ticket).catch(()=>null);
      if(id!==requestId)return;
      if(saved?.ok) storage="saved";
      else {
        await checkStorage();
        if(id!==requestId)return;
        message("Streaks imported. Couldn’t confirm a Keychain save. You may need to reconnect manually.");
      }
    }
    const rows=snapshot.friends.map((r,i)=>({...r,named:!!names[r.id],color:i%6,
      name:names[r.id] || (r.id?"Friend · "+r.id.slice(-5):"Private chat")}));
    rows.sort((a,b)=>b.days-a.days || a.name.localeCompare(b.name));
    const changed=data?.source!==source;
    data={rows,source,bytes:source==="file"?bytes:null,at,skipped:snapshot.skipped};
    if(source==="tiktok")resolveNames(data);
    if(changed && tab==="settings") show("home");
  } catch(error) {
    if(source==="tiktok" && !data && id===requestId){
      await disconnect().catch(()=>{});
      if(fromKeychain)await checkStorage();
    }
    if(id===requestId)message(error instanceof TypeError ? "The local session ended. Reopen Streak Saver in a-Shell." :
       error instanceof WebAssembly.RuntimeError ? "Couldn’t decode this file." : error.message);
  } finally {
    if(id===requestId){busy=false;render();}
  }
}
document.addEventListener("visibilitychange",()=>{
  if(!document.hidden && expiresAt && Date.now()>=expiresAt && !dismissed) quit();
});
async function quit(){
  requestId++;
  dismissed=true;
  clearTimeout(expiryTimer);
  data=null;
  dialog.close();
  sheet.replaceChildren();
  page.replaceChildren();
  try { await local("quit",{method:"POST",headers:{"X-Streak-Saver":"1"}}); }
  catch { document.body.replaceChildren(el("main","",el("p","hint","Close this window and stop the command in a-Shell.")));return; }
  document.body.replaceChildren(el("main","",el("h1","","Session ended"),el("p","hint","You can close this window.")));
}
$("#file-input").onchange=async e=>{
  const file=e.target.files[0];
  if(!file)return;
  dialog.close();
  try {
    if(!file.size || file.size>4194304) throw Error("Choose a nonempty streak file up to 4 MB.");
    await load("file",new Uint8Array(await file.arrayBuffer()));
  } catch(error){message(error.message||"Couldn’t open this file.");}
  e.target.value="";
};
$("#source").onclick=()=>openSheet("Data source",dataOptions(),el("p","hint",sourceNote()));
$("#close-sheet").onclick=()=>dialog.close();
dialog.onclose=()=>{
  if(!dialog.open){
    sheet.replaceChildren();
    if(data?.source==="tiktok" && tab!=="settings")render();
  }
};
dialog.onclick=e=>{if(e.target===dialog && e.clientY<dialog.getBoundingClientRect().top)dialog.close();};
document.querySelectorAll("[data-tab]").forEach(b=>b.onclick=()=>show(b.dataset.tab));
checkStorage().then(render);
