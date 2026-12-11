"use strict";

const $=id=>document.getElementById(id);
const token=location.hash.slice(1);
const ready=/^[a-f0-9]{64}$/.test(token);
let groups=[], ungrouped=[], active=null, connected=false, busy=false, activeView="configs";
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
async function request(path, body=""){
 if(!ready)throw Error("Open the private address printed by the launcher.");
 const response=await fetch(path,{method:"POST",headers:{Authorization:"Bearer "+token},body});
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

function statusText(text){$("status").textContent=text;}
function updateConnect(){
 $("active-profile").textContent=active?.name||(connected?"Existing local session":"No config selected");
 $("start").disabled=!active||busy||!ready;
 $("start").hidden=connected;
 $("stop").hidden=!connected;
 $("stop").disabled=busy;
}
function paintConnection(data){
 connected=Boolean(data.address);
 $("details").textContent=connected?"SOCKS5 "+data.address+"\nUsername: "+data.username+"\nPassword: "+data.password:"";
 $("details").hidden=!connected;
 $("no-details").hidden=connected;
 statusText(connected?"Local proxy listening":"Disconnected");
}
async function changeConnection(start){
 if(busy||start&&!active)return;
 busy=true;updateConnect();
 statusText(start?"Starting proxy…":"Stopping proxy…");
 try{
  paintConnection(await request(start?"/start":"/stop",start?active.config:""));
  if(connected)selectView("home");
 }catch(error){statusText(error.message);}
 finally{busy=false;updateConnect();}
}
$("start").addEventListener("click",()=>changeConnection(true));
$("stop").addEventListener("click",()=>changeConnection(false));

function protocol(profile){return {"openvpn-client":"OpenVPN","shadowsocks":"Shadowsocks","ssh":"SSH","vmess":"VMess","vless":"VLESS","trojan":"Trojan"}[profile.kind]||profile.kind;}
function profileRow(profile){
 const selected=active===profile;
 const row=node("div",selected?"profile-row selected":"profile-row");
 const pick=button("", "choose", ()=>{
   if(active===profile)return;
   if(connected||busy){statusText("Disconnect before switching profiles.");return;}
   active=profile;
   for(const current of $("library").querySelectorAll(".profile-row")){
    const b=current.querySelector("button.choose"), now=b===pick;
    current.classList.toggle("selected",now);b.setAttribute("aria-pressed",String(now));
   }
   statusText("Disconnected");updateConnect();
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
  if(!connected)statusText("Disconnected");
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
if(!ready)statusText("Open the private address printed by the launcher.");
else request("/state").then(data=>{paintConnection(data);updateConnect();}).catch(error=>statusText(error.message));
