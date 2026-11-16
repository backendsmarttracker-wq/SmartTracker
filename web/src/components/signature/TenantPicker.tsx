"use client";
import { useEffect, useRef, useState } from "react";
import { FiCheck, FiChevronDown, FiHome, FiSearch, FiX } from "react-icons/fi";
import { useWorkspace } from "./WorkspaceContext";
type Tenant = { id: string; name: string };
export default function TenantPicker() {
  const { account, admin } = useWorkspace();
  return <Picker key={JSON.stringify([account.id,account.roles,admin])} />;
}
function Picker() {
  const { account, admin, tenants, scope, setScope } = useWorkspace();
  const [open,setOpen]=useState(false),[draft,setDraft]=useState<string[] | null>(scope),[query,setQuery]=useState(""),[page,setPage]=useState(0),[revision,setRevision]=useState(0);
  const root=useRef<HTMLDivElement>(null),trigger=useRef<HTMLButtonElement>(null);
  const endpoint=admin ? "/api/admin/accounts" : "/api/accounts",key=JSON.stringify([endpoint,query,page,revision]);
  const [result,setResult]=useState<{key:string;rows:Tenant[];total:number;error?:string}>({key:"",rows:[],total:0});
  const [resolved,setResolved]=useState<Tenant | null>(null);
  const selectedId=scope?.length===1?scope[0]:null;
  useEffect(()=>{
    if(!selectedId || tenants.some((tenant)=>tenant.id===selectedId))return;
    const controller=new AbortController();
    fetch(`${endpoint}/${encodeURIComponent(selectedId)}`,{signal:controller.signal,cache:"no-store"}).then(async response=>{if(!response.ok)throw Error();return response.json();}).then(row=>{if(!controller.signal.aborted)setResolved({id:row.id,name:row.name});}).catch(()=>{});
    return ()=>controller.abort();
  },[selectedId,tenants,endpoint]);
  useEffect(()=>{
    if(!open)return;
    const controller=new AbortController(),timer=setTimeout(async()=>{
      try{const response=await fetch(`${endpoint}?size=20&page=${page}&search=${encodeURIComponent(query)}&sort=name,asc`,{signal:controller.signal,cache:"no-store"});const data=await response.json();if(!response.ok)throw Error(data?.message ?? "Accounts could not be loaded.");if(!controller.signal.aborted)setResult({key,rows:data.content,total:data.totalElements});}
      catch(error){if(!controller.signal.aborted)setResult({key,rows:[],total:0,error:error instanceof Error?error.message:"Accounts could not be loaded."});}
    },180);
    return ()=>{clearTimeout(timer);controller.abort();};
  },[open,endpoint,page,query,key]);
  useEffect(()=>{
    if(!open)return;
    const close=(event:PointerEvent)=>{if(!root.current?.contains(event.target as Node))setOpen(false);};
    document.addEventListener("pointerdown",close);return ()=>document.removeEventListener("pointerdown",close);
  },[open]);
  const allLabel=account.roles.includes("SUPER_ADMIN")?"All tenants":"All managed accounts";
  const label=scope===null?allLabel:scope.length===0?"No accounts":scope.length===1?(tenants.find(tenant=>tenant.id===selectedId)?.name ?? (resolved?.id===selectedId?resolved.name:null) ?? "1 account"):`${scope.length} accounts`;
  const loading=result.key!==key,rows=loading?[]:result.rows;
  function close(){setOpen(false);trigger.current?.focus();}
  return <div className="st-picker" ref={root} onKeyDown={event=>{if(event.key==="Escape"){event.stopPropagation();close();}}}>
    <button ref={trigger} className="st-button st-tenant" type="button" aria-expanded={open} aria-haspopup="dialog" onClick={()=>{setDraft(scope);setQuery("");setPage(0);setOpen(!open);}}><FiHome /><span>{label}</span><FiChevronDown /></button>
    {open && <div className="st-popover st-tenant-menu" role="dialog" aria-label="Tenant scope">
      <div className="st-popover-head"><strong>Tenant scope</strong><button className="st-icon-button" aria-label="Close tenant picker" onClick={close}><FiX /></button></div>
      <label className="st-search"><FiSearch /><input value={query} maxLength={200} onChange={event=>{setQuery(event.target.value);setPage(0);}} placeholder="Search accounts" aria-label="Search tenants" autoFocus /></label>
      <button className={`st-tenant-all ${draft===null?"is-active":""}`} role="checkbox" aria-checked={draft===null} onClick={()=>setDraft(null)}><FiHome /><strong>{allLabel}</strong>{draft===null && <FiCheck />}</button>
      <div className="st-tenant-options" aria-busy={loading}>{loading?<p role="status">Loading accounts…</p>:result.error?<p className="st-error" role="alert">{result.error} <button className="st-button st-small" onClick={()=>setRevision(value=>value+1)}>Retry</button></p>:rows.length?rows.map(tenant=><label key={tenant.id}><input type="checkbox" checked={draft?.includes(tenant.id) ?? false} disabled={Boolean(draft && draft.length>=1000 && !draft.includes(tenant.id))} onChange={event=>{const checked=event.target.checked;setDraft(current=>checked?[...(current ?? []),tenant.id]:(current ?? []).filter(id=>id!==tenant.id));}} /><span>{tenant.name}</span></label>):<p className="st-muted">No accounts match this search.</p>}</div>
      <div className="st-pagination" aria-label="Account result pages"><button className="st-button st-small" disabled={page===0} onClick={()=>setPage(value=>value-1)}>Previous</button><small>{loading?"…":`${result.total} accounts`}</small><button className="st-button st-small" disabled={loading || (page+1)*20>=result.total} onClick={()=>setPage(value=>value+1)}>Next</button></div>
      <footer><button className="st-button st-small" onClick={()=>setDraft([])}>Clear</button><small>{draft===null?allLabel:`${draft.length} selected`}</small><button className="st-button st-primary st-small" onClick={()=>{setScope(draft);close();}}>Apply</button></footer>
    </div>}
  </div>;
}
