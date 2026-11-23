"use client";
import {useState,type FormEvent} from "react";
import {FiX} from "react-icons/fi";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import DevicePicker from "./DevicePicker";
import {useWorkspace} from "./WorkspaceContext";
import {geoRequest} from "./geo";
import type {DataRow} from "./data";
import styles from "./RegistrationForms.module.css";
export default function SimEditDialog({row,onClose,onSaved}:{row:DataRow;onClose:()=>void;onSaved:()=>void}){
 const {account,scope}=useWorkspace();
 const details=row.details&&typeof row.details==="object"?row.details as Record<string,unknown>:{};
 const [form,setForm]=useState({number:String(row.number??""),carrier:String(row.carrier??"MTN Nigeria"),iccid:String(row.iccid??""),organisationId:String(row.organisationId??(scope?.length===1?scope[0]:account.organisationId??"")),deviceId:String(row.deviceId??""),status:String(row.status??"inactive").toLowerCase(),dataPlan:String(details.dataPlan??""),dataUsedMb:String(details.dataUsedMb??""),planExpiry:String(details.planExpiry??""),apn:String(details.apn??"")});
 const [busy,setBusy]=useState(false),[error,setError]=useState("");
 const set=(key:keyof typeof form,value:string)=>setForm(current=>({...current,[key]:value}));
 async function save(event:FormEvent){event.preventDefault();if(busy)return;setBusy(true);setError("");try{await geoRequest(row.source?"/api/sim-inventory/"+row.source+"/"+row.sourceId:"/api/sim-inventory",row.source?"PUT":"POST",{...form,status:["active","inactive","expired"].includes(form.status)?form.status:"inactive",iccid:form.iccid||null,deviceId:form.deviceId||null,planExpiry:form.planExpiry||null,dataUsedMb:form.dataUsedMb===""?null:Number(form.dataUsedMb)});onSaved();}catch(cause){setError((cause as Error).message);}finally{setBusy(false);}}
 return <Modal title={row.source?"Edit SIM":"Add SIM"} busy={busy} onClose={onClose} className={styles.shell}><form onSubmit={save}>
 <header><div><h2>{row.source?"Edit SIM":"Add SIM"}</h2><p>SIM identity, subscription and device link</p></div><button type="button" className="st-icon-button" aria-label="Close" disabled={busy} onClick={onClose}><FiX/></button></header>
 <div className={styles.body}>{error&&<p className="st-error" role="alert">{error}</p>}
 {!row.source&&<section className={styles.section}><h3>Account</h3><AccountPicker endpoint="/api/accounts" label="SIM owner account" required emptyLabel="Select account" value={form.organisationId} disabled={busy} onChange={id=>setForm(current=>({...current,organisationId:id,deviceId:""}))}/></section>}
 <section className={styles.section}><h3>SIM details</h3><div className={styles.grid}>
 <label>Phone number *<input required inputMode="tel" maxLength={20} pattern="\\+?[0-9 ()-]{7,20}" value={form.number} disabled={busy} placeholder="+234…" onChange={e=>set("number",e.target.value)}/></label>
 <label>Carrier / provider *<input required list="sim-carrier-examples" maxLength={64} value={form.carrier} disabled={busy} onChange={e=>set("carrier",e.target.value)}/><datalist id="sim-carrier-examples">{["MTN Nigeria","Airtel Nigeria","Glo","9mobile","Global roaming"].map(carrier=><option key={carrier} value={carrier}/>)}</datalist></label>
 <label>ICCID / SIM serial<input pattern="[0-9]{8,24}" maxLength={24} value={form.iccid} disabled={busy} onChange={e=>set("iccid",e.target.value)}/></label>
 <label>Status<select value={["active","inactive","expired"].includes(form.status)?form.status:"inactive"} disabled={busy} onChange={e=>set("status",e.target.value)}><option value="active">Active</option><option value="inactive">Inactive</option><option value="expired">Expired</option></select></label>
 </div>{!row.source&&<div><label>Link to device (optional)</label><DevicePicker label="Linked device" value={form.deviceId} disabled={busy||!form.organisationId} onChange={id=>set("deviceId",id)}/></div>}</section>
 <section className={styles.section}><h3>Data plan</h3><div className={styles.grid}>
 <label>Plan specification<input value={form.dataPlan} maxLength={120} disabled={busy} placeholder="e.g. 500 MB IoT monthly" onChange={e=>set("dataPlan",e.target.value)}/></label>
 <label>Data used (MB)<input type="number" min="0" step="0.01" value={form.dataUsedMb} disabled={busy} onChange={e=>set("dataUsedMb",e.target.value)}/></label>
 <label>Plan expiry<input type="date" value={form.planExpiry} disabled={busy} onChange={e=>set("planExpiry",e.target.value)}/></label>
 <label>APN<input value={form.apn} maxLength={120} disabled={busy} onChange={e=>set("apn",e.target.value)}/></label>
 </div></section></div><footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy?"Saving…":row.source?"Save changes":"Add SIM"}</button></footer>
 </form></Modal>;
}
