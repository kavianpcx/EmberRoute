"use strict";

const $=id=>document.getElementById(id);
const token=location.hash.slice(1);
const ready=/^[a-f0-9]{64}$/.test(token);
let groups=[], ungrouped=[], active=null, connected=false, busy=false, activeView="home";
let collection=false, replaceGroup=null, importBusy=false, shareProfile=null, shareAttempt=0;

function node(tag, className, text) {
 const el=document.createElement(tag);
 if(className)el.className=className;
 if(text!==undefined)el.textContent=text;
 return el;
}
function icon(name){
 const ns="http://www.w3.org/2000/svg";
 const el=document.createElementNS(ns,"svg"), use=document.createElementNS(ns,"use");
 el.setAttribute("aria-hidden","true");use.setAttribute("href","#icon-"+name);el.append(use);
 return el;
}
function button(label, className, click, glyph) {
 const b=node("button",className);b.type="button";
 if(glyph)b.append(icon(glyph));b.append(label);b.addEventListener("click",click);return b;
}
async function request(path, body="", consent=false){
 if(!ready)throw Error("Open the private address printed by the launcher.");
 const headers={Authorization:"Bearer "+token};
 if(consent)headers["X-Ember-Tunnel-Consent"]="confirmed";
 const response=await fetch(path,{method:"POST",headers,body});
 if(!response.ok)throw Error("The launcher rejected the request. Reopen its private address if needed.");
 const data=await response.json();
 if(data.error)throw Error(data.error);
 return data;
}
function selectView(next) {
 activeView=next;
 for(const item of document.querySelectorAll(".nav")){
  if(item.dataset.view===next)item.setAttribute("aria-current","page");
  else item.removeAttribute("aria-current");
 }
 for(const view of document.querySelectorAll(".view"))view.hidden=view.id!=="view-"+next;
}
for(const item of document.querySelectorAll(".nav"))item.addEventListener("click",()=>selectView(item.dataset.view));

const tunnelStates=new Set(["disconnected","connecting","ready","stopping","error"]);
let mode="", phase="disconnected", elevated=true, stateAvailable=false, stateGeneration=0;
let lastOperationError="";

function statusText(text){$("status").textContent=text;}
function description(text){$("state-description").textContent=text;}
function updateConnect(){
 $("active-profile").textContent=active?.name||(connected?"Existing local session":"No config selected");
 $("active-description").textContent=active?protocol(active):"Use the + at the top to add a config.";
 $("choose-config").hidden=!active;
 $("start").disabled=busy||!stateAvailable||!ready||!elevated||phase==="connecting"||phase==="stopping";
 $("start").setAttribute("aria-label",active?"Connect":"Add a profile");
 $("start").hidden=connected;
 $("stop").hidden=!connected;
 $("stop").disabled=busy||phase==="stopping";
 $("power-ring").dataset.state=phase;
}
function paintConnection(data){
 stateAvailable=true;
 mode=data.mode==="tunnel"?"tunnel":data.mode==="unavailable"?"unavailable":"proxy";
 const tunnel=mode==="tunnel";
 elevated=!tunnel||!data.needsElevation;
 if(mode==="unavailable"){
  connected=false;phase="disconnected";elevated=false;
  $("brand-caption").textContent="WINDOWS PREVIEW";
  $("routing-title").textContent="Interface preview";
  $("routing-copy").textContent="Manage and share profiles. This build cannot create a proxy or a system-wide tunnel.";
  statusText("Not connected");
  description("Windows tunneling is unavailable in this interface preview.");
  $("details").textContent="";$("details").hidden=true;
  updateConnect();return;
 }
 $("brand-caption").textContent=tunnel?"PERSONAL TUNNEL":"LOCAL PROXY";
 $("routing-title").textContent=tunnel?"Windows tunnel":"Local SOCKS5 only";
 $("routing-copy").textContent=tunnel?"Connecting changes Windows network routes for this device. Disconnect when you are finished.":"Only apps configured to use the local SOCKS5 proxy are routed through it. This is not a system-wide VPN.";
 if(tunnel){
  phase=tunnelStates.has(data.state)?data.state:"error";
  connected=phase==="ready"||phase==="connecting"||phase==="stopping";
  const labels={disconnected:"Not connected",connecting:"Connecting…",ready:"Tunnel ready",stopping:"Disconnecting…",error:"Could not start"};
  const copy={disconnected:"Choose a config, then tap the power button.",connecting:"Setting up the Windows connection.",ready:"Windows has opened the tunnel.",stopping:"Restoring the connection.",error:"Check your configuration and try again."};
  statusText(labels[phase]);
  if(phase==="ready")lastOperationError="";
  description(data.message||lastOperationError||(!elevated?(data.nativeShell?"Windows tunneling is unavailable in this unprivileged preview.":"Close EmberRoute and run it as administrator to connect."):copy[phase]));
  $("stop").setAttribute("aria-label",phase==="connecting"?"Cancel connection":"Disconnect");
  $("details").textContent=phase==="ready"&&typeof data.adapter==="string"?"Adapter: "+data.adapter:"";
 }else{
  connected=Boolean(data.address);phase=connected?"ready":"disconnected";
  statusText(connected?"Local proxy listening":"Not connected");
  description(connected?"Configure the apps you want to route through this proxy. This does not confirm the remote server is reachable.":"Choose a config, then tap the power button.");
  $("stop").setAttribute("aria-label","Disconnect");
  $("details").textContent=connected?"SOCKS5 "+data.address+"\nUsername: "+data.username+"\nPassword: "+data.password:"";
 }
 $("details").hidden=!$("details").textContent;
 updateConnect();
}
async function changeConnection(start,consent=false){
 if(busy||start&&!active)return;
 busy=true;stateGeneration++;lastOperationError="";phase=start?"connecting":"stopping";updateConnect();
 statusText(start?(mode==="tunnel"?"Connecting…":"Starting proxy…"):"Disconnecting…");
 description(start?"Setting up the selected connection.":"Stopping the current connection.");
 try{
  paintConnection(await request(start?"/start":"/stop",start?active.config:"",consent));
 }catch(error){phase="error";statusText("Could not "+(start?"connect":"disconnect"));lastOperationError=error.message;description(error.message);}
 finally{busy=false;updateConnect();}
}
$("start").addEventListener("click",()=>{
 if(!active){openImport(false);return;}
 if(mode==="tunnel")$("tunnel-consent").showModal();else changeConnection(true);
});
$("stop").addEventListener("click",()=>changeConnection(false));
$("choose-config").addEventListener("click",()=>selectView("configs"));
$("consent-cancel").addEventListener("click",()=>$("tunnel-consent").close());
$("consent-confirm").addEventListener("click",()=>{$("tunnel-consent").close();if(elevated&&mode==="tunnel")changeConnection(true,true);});
let readingState=false;
async function syncState(){
 if(busy||readingState||!ready)return;
 readingState=true;
 const generation=stateGeneration;
 try{
  const data=await request("/state");
  if(!busy&&generation===stateGeneration)paintConnection(data);
 }catch(error){if(!stateAvailable){statusText("Launcher unavailable");description(error.message);}}
 finally{readingState=false;}
}
function protocol(profile){return {"openvpn-client":"OpenVPN","shadowsocks":"Shadowsocks","ssh":"SSH","vmess":"VMess","vless":"VLESS","trojan":"Trojan"}[profile.kind]||profile.kind;}
function profileRow(profile){
 const selected=active===profile;
 const row=node("div",selected?"profile-row selected":"profile-row");
 const pick=button("", "choose", ()=>{
   if(active===profile)return;
   if(connected||busy){description("Disconnect before switching profiles.");return;}
   active=profile;
   for(const current of $("library").querySelectorAll(".profile-row")){
    const b=current.querySelector("button.choose"), now=b===pick;
    current.classList.toggle("selected",now);b.setAttribute("aria-pressed",String(now));
   }
   updateConnect();
 },"radio");
 pick.setAttribute("aria-pressed",String(selected));
 const body=node("span","profile-label");
 const title=node("strong","",profile.name);title.dir="auto";
 body.append(title,node("span","",protocol(profile)));
 pick.append(body);
 const share=button("Share","profile-share",()=>openShare(profile),"link");
 share.setAttribute("aria-label","Share "+profile.name);
 row.append(pick,share);
 return row;
}
function render(){
 $("library").replaceChildren();
 for(const group of groups){
  const box=node("details","group");
  box.open=group.open;
  box.addEventListener("toggle",()=>group.open=box.open);
  const title=node("summary"), name=node("span","group-name",group.name);name.dir="auto";
  const arrow=icon("chevron");arrow.classList.add("group-chevron");
  title.append(icon("stack"),name,node("small","",String(group.profiles.length)),arrow);
  const actions=node("div","group-actions");
  actions.append(button("Replace from clipboard or file","quiet",()=>openImport(true,group)));
  const panel=node("div","group-contents");
  panel.append(actions,...group.profiles.map(profileRow));
  box.append(title,panel);$("library").append(box);
 }
 for(const profile of ungrouped)$("library").append(profileRow(profile));
 const size=ungrouped.length+groups.reduce((sum,g)=>sum+g.profiles.length,0);
 $("counts").textContent=size+" profile"+(size===1?"":"s")+(groups.length?" · "+groups.length+" collection"+(groups.length===1?"":"s"):"");
 $("empty").hidden=size>0;
 updateConnect();
}
function openImport(asCollection, oldGroup=null){
 collection=asCollection;replaceGroup=oldGroup;$("import-form").reset();
 $("import-title").textContent=oldGroup?"Replace collection":asCollection?"Import collection":"Import config";
 $("import-caption").textContent=asCollection?"Paste subscription contents (links or base64), or a JSON array. This does not fetch any website.":"Paste one VLESS, VMess, Trojan or Shadowsocks link, or one supported outbound JSON object.";
 $("group-name").hidden=$("group-label").hidden=!asCollection;$("group-name").value=oldGroup?.name||"";
 $("import-feedback").textContent="";$("import-dialog").showModal();(asCollection?$("group-name"):$("profile")).focus();
}
$("new-profile").addEventListener("click",()=>openImport(false));
$("empty-import").addEventListener("click",()=>openImport(false));
$("new-group").addEventListener("click",()=>openImport(true));
$("import-cancel").addEventListener("click",()=>{if(!importBusy)$("import-dialog").close()});
$("import-dialog").addEventListener("cancel",e=>{if(importBusy)e.preventDefault()});
$("file").addEventListener("change",async()=>{
 const file=$("file").files?.[0];
 if(!file)return;
 if(file.size>512*1024){$("import-feedback").textContent="Choose a file up to 512 KB.";return;}
 try{$("profile").value=await file.text();$("import-feedback").textContent="";}catch{$("import-feedback").textContent="Could not read the file.";}
});
$("import-form").addEventListener("submit",async e=>{
 e.preventDefault();if(importBusy)return;
 const name=$("group-name").value.trim();
 if(collection&&!name){$("import-feedback").textContent="Enter a collection name.";$("group-name").focus();return;}
 if(replaceGroup&&(connected||busy)&&replaceGroup.profiles.includes(active)){
  $("import-feedback").textContent="Disconnect before replacing the active collection.";return;
 }
 importBusy=true;$("import-confirm").disabled=$("import-cancel").disabled=true;
 $("import-feedback").textContent="";
 try{
  const {profiles}=await request("/import",$("profile").value);
  if(!collection&&profiles.length!==1)throw Error("Use Import collection for multiple profiles.");
  if(replaceGroup){
   if(replaceGroup.profiles.includes(active))active=profiles[0];
   replaceGroup.name=name;replaceGroup.profiles=profiles;replaceGroup.open=true;
  }else if(collection)groups.push({name,profiles,open:true});
  else ungrouped.push(profiles[0]);
  if(!active)active=profiles[0];
  $("profile").value="";$("import-dialog").close();render();

 }catch(error){$("import-feedback").textContent=error.message;}
 finally{importBusy=false;$("import-confirm").disabled=$("import-cancel").disabled=false;}
});
$("import-dialog").addEventListener("close",()=>{$("import-form").reset();$("import-feedback").textContent="";replaceGroup=null;});

function openShare(profile){
 shareProfile=profile;
 $("share-title").textContent="Share "+profile.name;
 $("copy-share").textContent=profile.link?"Copy link":"Copy JSON";
 $("qr-image").hidden=true;$("qr-image").removeAttribute("src");
 $("manual-copy").value="";$("manual-copy").hidden=true;$("share-feedback").textContent="";
 $("share-dialog").showModal();
}
function shareText(profile){return profile.link||JSON.stringify(JSON.parse(profile.config));}
$("share-close").addEventListener("click",()=>$("share-dialog").close());
$("share-dialog").addEventListener("close",()=>{
 shareProfile=null;shareAttempt++;$("qr-share").disabled=false;
 $("qr-image").hidden=true;$("qr-image").removeAttribute("src");
 $("manual-copy").hidden=true;$("manual-copy").value="";$("share-feedback").textContent="";
});
$("copy-share").addEventListener("click",async()=>{
 if(!shareProfile)return;
 const profile=shareProfile, text=shareText(profile);
 try{
  if(!navigator.clipboard)throw Error();
  await navigator.clipboard.writeText(text);
  if(shareProfile===profile)$("share-feedback").textContent="Copied. Clear your clipboard after sharing.";
 }catch{
  if(shareProfile!==profile)return;
  $("manual-copy").hidden=false;$("manual-copy").value=text;$("manual-copy").select();
  $("share-feedback").textContent="Clipboard permission unavailable. Copy the selected text manually.";
 }
});
$("qr-share").addEventListener("click",async()=>{
 if(!shareProfile)return;
 const attempt=++shareAttempt;
 $("qr-share").disabled=true;$("share-feedback").textContent="";
 try{
  const result=await request("/qr",shareText(shareProfile));
  if(attempt!==shareAttempt)return;
  if(!/^data:image\/png;base64,[A-Za-z0-9+/=]+$/.test(result.image||""))throw Error("Could not display the QR code.");
  $("qr-image").src=result.image;$("qr-image").hidden=false;
 }catch(error){if(attempt===shareAttempt)$("share-feedback").textContent=error.message;}
 finally{if(attempt===shareAttempt)$("qr-share").disabled=false;}
});
$("export-share").addEventListener("click",()=>{
 if(!shareProfile)return;
 const file=URL.createObjectURL(new Blob([shareProfile.config],{type:"application/json"}));
 const download=node("a");download.href=file;download.download="emberroute-config.json";
 document.body.append(download);download.click();download.remove();setTimeout(()=>URL.revokeObjectURL(file),1000);
 $("share-feedback").textContent="Export requested. Store the downloaded file securely.";
});
render();
if(!ready)description("Open the private address printed by the launcher.");
else{syncState();setInterval(()=>{if(mode==="tunnel")syncState();},1600);}
