"use client";
import { useEffect, useState, type FormEvent } from "react";
import { FiChevronDown, FiChevronUp, FiX } from "react-icons/fi";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import { useWorkspace } from "./WorkspaceContext";
import { OBJECT_ICON_OPTIONS } from "@/lib/objectIcons";
import { geoRequest } from "./geo";
import styles from "./RegistrationForms.module.css";
type Pack = { id:string; planName:string; available:number; revoked:boolean; durationDays:number };
const protocols=[{id:"gt06",name:"GT06 / Concox",models:["GT06N"]},{id:"teltonika",name:"Teltonika Codec 8 / 8E",models:["FMB920","FMC130"]},{id:"jt808",name:"JT/T 808",models:[]},{id:"jt1078",name:"JT/T 1078 video",models:[]},{id:"mettax",name:"MettaX",models:["MC202P"]}];
export default function DeviceCreateDialog({vehicle,onClose,onSaved}:{vehicle:boolean;onClose:()=>void;onSaved:()=>void}){
 const {account,scope}=useWorkspace();
 const [form,setForm]=useState({name:"",imei:"",vehiclePlate:"",deviceType:"GPS Tracker",simCard:"",protocol:"gt06",model:"",mobileCarrier:"MTN Nigeria",simIccid:"",simApn:"",objectIcon:"car",notes:"",odometerKm:"",organisationId:scope?.length===1?scope[0]:account.organisationId??"",licencePackId:"",vehicleMake:"",vehicleModel:"",vehicleOwner:"",driverName:"",driverContact:"",insuranceExpiry:"",installDate:new Date().toISOString().slice(0,10)});
 const [deviceOpen,setDeviceOpen]=useState(!vehicle),[busy,setBusy]=useState(false),[error,setError]=useState("");
 const [inventory,setInventory]=useState<{key:string;packs:Pack[];error:string}>({key:"",packs:[],error:""});
 const set=(key:keyof typeof form,value:string)=>setForm(current=>({...current,[key]:value}));
 const accountId=form.organisationId;
 useEffect(()=>{if(!accountId)return;const controller=new AbortController();fetch("/api/licences?organisationId="+encodeURIComponent(accountId)+"&size=100",{signal:controller.signal,cache:"no-store"}).then(async response=>{const body=await response.json();if(!response.ok)throw Error(body?.message??"Licence inventory unavailable");return body;}).then(body=>{if(!controller.signal.aborted)setInventory({key:accountId,packs:(body.content??[]).filter((pack:Pack)=>!pack.revoked&&pack.available>0),error:""});}).catch(cause=>{if(!controller.signal.aborted)setInventory({key:accountId,packs:[],error:(cause as Error).message});});return()=>controller.abort();},[accountId]);
 const packs=inventory.key===accountId?inventory.packs:[];
 const field=(key:keyof typeof form,label:string,options:{required?:boolean;type?:string;maxLength?:number;placeholder?:string}={})=><label>{label}<input {...options} value={form[key]} disabled={busy} onChange={event=>set(key,event.target.value)}/></label>;
 async function save(event:FormEvent){event.preventDefault();if(busy)return;setBusy(true);setError("");try{const keys=["vehicleMake","vehicleModel","vehicleOwner","driverName","driverContact","insuranceExpiry","installDate"] as const;const registrationDetails=Object.fromEntries(keys.map(key=>[key,form[key]||null]));await geoRequest("/api/devices","POST",{...form,name:form.name.trim(),imei:form.imei.trim(),simIccid:form.simIccid||null,licencePackId:form.licencePackId||null,odometerKm:form.odometerKm===""?null:Number(form.odometerKm),registrationDetails});onSaved();}catch(cause){setError((cause as Error).message);}finally{setBusy(false);}}
 return <Modal title={vehicle?"Add vehicle":"Add device"} busy={busy} onClose={onClose} className={styles.shell}><form onSubmit={save}>
 <header><div><h2>{vehicle?"Add vehicle":"Add device"}</h2><p>{vehicle?"Vehicle details and linked tracker":"Tracker, SIM and account details"}</p></div><button type="button" className="st-icon-button" aria-label="Close" disabled={busy} onClick={onClose}><FiX/></button></header>
 <div className={styles.body}>{error&&<p className="st-error" role="alert">{error}</p>}
 <section className={styles.section}><h3>Account & ownership</h3><AccountPicker endpoint="/api/accounts" label="Owner account" required emptyLabel="Select account" value={accountId} disabled={busy} onChange={id=>setForm(current=>({...current,organisationId:id,licencePackId:""}))}/></section>
 <section className={styles.section}><h3>{vehicle?"Vehicle details":"Device name & vehicle"}</h3><div className={styles.grid}>
 {field("name",vehicle?"Vehicle name *":"Device name *",{required:true,maxLength:120,placeholder:vehicle?"e.g. Delivery van 01":"e.g. Main tracker"})}
 {field("vehiclePlate","Licence plate"+(vehicle?" *":""),{required:vehicle,maxLength:40,placeholder:"e.g. ABC 123 XY"})}
 {vehicle&&<>{field("vehicleMake","Make",{maxLength:80,placeholder:"e.g. Toyota"})}{field("vehicleModel","Model",{maxLength:80,placeholder:"e.g. Hilux"})}{field("vehicleOwner","Owner",{maxLength:120})}{field("driverName","Driver",{maxLength:120})}{field("driverContact","Driver contact",{maxLength:40,type:"tel"})}{field("insuranceExpiry","Insurance expiry",{type:"date"})}</>}
 <label>Map icon<select value={form.objectIcon} disabled={busy} onChange={e=>set("objectIcon",e.target.value)}>{OBJECT_ICON_OPTIONS.map(icon=><option key={icon.key} value={icon.key}>{icon.label}</option>)}</select></label>
 <label>Odometer (km)<input type="number" min="0" max="10000000" step="0.001" placeholder="Current dashboard mileage" value={form.odometerKm} disabled={busy} onChange={e=>set("odometerKm",e.target.value)}/></label>
 </div></section>
 <section className={styles.section}><button type="button" className={styles.toggle} aria-expanded={deviceOpen} aria-controls="register-tracker-fields" onClick={()=>setDeviceOpen(!deviceOpen)}><span>Device details <small> · tracker required</small></span>{deviceOpen?<FiChevronUp/>:<FiChevronDown/>}</button>
 <div id="register-tracker-fields" hidden={!deviceOpen}><div className={styles.grid}>
 <label>{["jt808","jt1078"].includes(form.protocol)?"Terminal ID *":"Device IMEI *"}<input required inputMode="numeric" pattern="[0-9]{10,20}" title="10 to 20 digits" placeholder="Enter device identifier" value={form.imei} disabled={busy} onInvalid={()=>setDeviceOpen(true)} onChange={e=>set("imei",e.target.value.replace(/\D/g,""))}/></label>
 <label>Device category<select value={form.deviceType} disabled={busy} onChange={e=>set("deviceType",e.target.value)}>{["GPS Tracker","Asset Tracker","Dashcam","Fuel Sensor"].map(type=><option key={type}>{type}</option>)}</select></label>
 <label>Protocol *<select value={form.protocol} disabled={busy} onChange={e=>setForm(current=>({...current,protocol:e.target.value,model:""}))}>{protocols.map(protocol=><option key={protocol.id} value={protocol.id}>{protocol.name}</option>)}</select></label>
 <label>Device model<input list="register-models" value={form.model} maxLength={128} placeholder="Choose or enter a compatible model" disabled={busy} onChange={e=>set("model",e.target.value)}/><datalist id="register-models">{protocols.find(protocol=>protocol.id===form.protocol)?.models.map(model=><option key={model} value={model}/>)}</datalist></label>
 <label className={styles.wide}>Licence pack<select value={form.licencePackId} disabled={busy||!accountId} onChange={e=>set("licencePackId",e.target.value)}><option value="">Assign later</option>{packs.map(pack=><option key={pack.id} value={pack.id}>{pack.planName} · {pack.available} available · {pack.durationDays} days</option>)}</select>{accountId&&inventory.key===accountId&&(inventory.error?<small>{inventory.error}</small>:!packs.length?<small>No available licence seats. You can register the device and assign a seat later.</small>:null)}</label>
 </div></div></section>
 <section className={styles.section}><h3>SIM & installation</h3><div className={styles.grid}>
 <label>SIM operator<input list="register-carriers" maxLength={40} value={form.mobileCarrier} disabled={busy} onChange={e=>set("mobileCarrier",e.target.value)}/><datalist id="register-carriers">{["MTN Nigeria","Airtel Nigeria","Glo","9mobile"].map(carrier=><option key={carrier} value={carrier}/>)}</datalist></label>
 {field("simCard","SIM number",{type:"tel",maxLength:24,placeholder:"+234…"})}{field("simIccid","ICCID / SIM serial",{maxLength:24})}{field("simApn","APN",{maxLength:120})}{field("installDate","Installation date",{type:"date"})}
 </div><label>Notes<textarea rows={2} maxLength={1000} value={form.notes} disabled={busy} placeholder="Installation details or customer instructions" onChange={e=>set("notes",e.target.value)}/></label></section>
 </div><footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy?"Saving…":vehicle?"Add vehicle":"Register device"}</button></footer></form></Modal>;
}
