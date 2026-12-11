"use strict";
const token=location.hash.slice(1);
const status=document.querySelector("#status");
const detail=document.querySelector("#details");
const profile=document.querySelector("#profile");
const buttons=[document.querySelector("#start"),document.querySelector("#stop")];
async function act(action){
 if(!/^[a-f0-9]{64}$/.test(token)){status.textContent="Open the private address printed by the launcher.";return;}
 buttons.forEach(b=>b.disabled=true);
 try{
  const response=await fetch(action,{method:"POST",headers:{"Authorization":"Bearer "+token},body:action==="/start"?profile.value:""});
  if(!response.ok)throw Error();
  const data=await response.json();
  if(data.error){status.textContent=data.error;return;}
  status.textContent=data.state;
  detail.textContent=data.address?"SOCKS5 "+data.address+" · User: "+data.username+" · Password: "+data.password:"";
  detail.hidden=!data.address;
  if(data.address)profile.value="";
 }catch{status.textContent="Cannot reach the launcher. Check the launcher window.";}
 finally{buttons.forEach(b=>b.disabled=false);}
}
buttons[0].addEventListener("click",()=>act("/start"));
buttons[1].addEventListener("click",()=>act("/stop"));
