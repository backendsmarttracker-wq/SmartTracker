"use client";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { FiCheck, FiChevronDown, FiHome, FiSearch, FiX } from "react-icons/fi";
import { useWorkspace } from "./WorkspaceContext";
type Tenant = { id: string; name: string };
type AccountPage = { content: Tenant[]; totalElements: number; totalPages?: number; last?: boolean };
/** Account pages shared by every picker for the session: shown instantly, refreshed in the background after 60 s. */
const accountPages = new Map<string, { at: number; data: AccountPage }>();
const inflight = new Map<string, Promise<AccountPage>>();
function accountUrl(endpoint: string, page: number, query: string) { return `${endpoint}?size=20&page=${page}&search=${encodeURIComponent(query)}&sort=name,asc`; }
function loadAccounts(url: string, signal?: AbortSignal): Promise<AccountPage> {
  const running = inflight.get(url);
  if (running) return running;
  const request = fetch(url, { signal, cache: "no-store" }).then(async (response) => {
    const data = await response.json();
    if (!response.ok || !Array.isArray(data.content) || !Number.isFinite(data.totalElements)) throw Error(data?.message ?? "Accounts could not be loaded.");
    accountPages.set(url, { at: Date.now(), data });
    return data as AccountPage;
  }).finally(() => inflight.delete(url));
  inflight.set(url, request);
  return request;
}
export default function TenantPicker() {
  const { account, admin } = useWorkspace();
  return <Picker key={JSON.stringify([account.id,account.roles,account.moduleAccess,admin])} />;
}
function Picker() {
  const { account, admin, tenants, scope, setScope } = useWorkspace();
  const [open,setOpen]=useState(false),[draft,setDraft]=useState<string[] | null>(scope),[query,setQuery]=useState(""),[page,setPage]=useState(0),[revision,setRevision]=useState(0);
  const root=useRef<HTMLDivElement>(null),trigger=useRef<HTMLButtonElement>(null),panel=useRef<HTMLDivElement>(null),list=useRef<HTMLDivElement>(null),sentinel=useRef<HTMLDivElement>(null);
  const endpoint=admin ? "/api/admin/accounts" : "/api/accounts",key=JSON.stringify([endpoint,query,revision]);
  const [result,setResult]=useState<{key:string;rows:Tenant[];total:number;page:number;hasMore:boolean;error?:string}>({key:"",rows:[],total:0,page:-1,hasMore:false});
  const [resolved,setResolved]=useState<Tenant | null>(null);
  useEffect(()=>{const url=accountUrl(endpoint,0,"");if(!accountPages.has(url))void loadAccounts(url).catch(()=>undefined);},[endpoint]);
  const selectedId=scope?.length===1?scope[0]:null;
  useLayoutEffect(()=>{
    if(!open||!panel.current)return;
    const popup=panel.current;popup.showPopover();
    function place(){const anchor=trigger.current?.getBoundingClientRect();if(!anchor)return;const width=window.visualViewport?.width??innerWidth,height=window.visualViewport?.height??innerHeight;popup.style.maxHeight=`${Math.min(440,height-32)}px`;const box=popup.getBoundingClientRect();popup.style.left=`${Math.max(16,Math.min(anchor.right-box.width,width-box.width-16))}px`;popup.style.top=`${Math.max(16,Math.min(anchor.bottom+8,height-box.height-16))}px`;}
    place();popup.querySelector<HTMLInputElement>('input[type="search"]')?.focus();
    const observer=new ResizeObserver(place);observer.observe(popup);
    window.addEventListener("resize",place);window.addEventListener("scroll",place);window.visualViewport?.addEventListener("resize",place);
    return()=>{observer.disconnect();window.removeEventListener("resize",place);window.removeEventListener("scroll",place);window.visualViewport?.removeEventListener("resize",place);if(popup.isConnected&&popup.matches(":popover-open"))popup.hidePopover();};
  },[open]);
  useEffect(()=>{
    if(!selectedId || tenants.some((tenant)=>tenant.id===selectedId))return;
    const controller=new AbortController();
    fetch(`${endpoint}/${encodeURIComponent(selectedId)}`,{signal:controller.signal,cache:"no-store"}).then(async response=>{if(!response.ok)throw Error();return response.json();}).then(row=>{if(!controller.signal.aborted)setResolved({id:row.id,name:row.name});}).catch(()=>{});
    return ()=>controller.abort();
  },[selectedId,tenants,endpoint]);
  useEffect(()=>{
    if(!open)return;
    const url=accountUrl(endpoint,page,query),cached=accountPages.get(url);
    const controller=new AbortController(),timer=setTimeout(async()=>{
      try{const data=cached&&Date.now()-cached.at<60000?cached.data:await loadAccounts(url,controller.signal);if(!controller.signal.aborted)setResult(previous=>({key,rows:page===0||previous.key!==key?data.content:[...new Map([...previous.rows,...data.content].map((row:Tenant)=>[row.id,row])).values()],total:data.totalElements,page,hasMore:data.content.length>0&&(page+1)*20<data.totalElements}));}
      catch(error){if(!controller.signal.aborted)setResult(previous=>({key,rows:previous.key===key?previous.rows:[],total:previous.key===key?previous.total:0,page,hasMore:false,error:error instanceof Error?error.message:"Accounts could not be loaded."}));}
    },cached||!query?0:180);
    return ()=>{clearTimeout(timer);controller.abort();};
  },[open,endpoint,page,query,key]);
  useEffect(()=>{
    if(!open)return;
    const close=(event:PointerEvent)=>{if(!root.current?.contains(event.target as Node))setOpen(false);};
    document.addEventListener("pointerdown",close);return ()=>document.removeEventListener("pointerdown",close);
  },[open]);
  const allLabel=account.roles.includes("SUPER_ADMIN")?"All accounts":"All managed accounts";
  const label=scope===null?allLabel:scope.length===0?"No accounts":scope.length===1?(tenants.find(tenant=>tenant.id===selectedId)?.name ?? (resolved?.id===selectedId?resolved.name:null) ?? "1 account"):`${scope.length} accounts`;
  const loading=result.key!==key||result.page!==page,rows=result.key===key?result.rows:[];
  useEffect(()=>{
    if(!open||loading||result.key!==key||!result.hasMore||result.error||!sentinel.current||!list.current)return;
    const observer=new IntersectionObserver(entries=>{if(entries.some(entry=>entry.isIntersecting))setPage(current=>current+1);},{root:list.current,rootMargin:"0px 0px 40px 0px"});
    observer.observe(sentinel.current);return()=>observer.disconnect();
  },[open,loading,key,result.key,result.hasMore,result.error,result.page]);
  function close(){panel.current?.hidePopover();setOpen(false);trigger.current?.focus();}
  return <div className="st-picker" ref={root} onKeyDown={event=>{if(event.key==="Escape"){event.stopPropagation();close();}}}>
    <button ref={trigger} className="st-button st-tenant" type="button" aria-expanded={open} aria-haspopup="dialog" onClick={()=>{setDraft(scope);setQuery("");setPage(0);setOpen(!open);}}><FiHome /><span>{label}</span><FiChevronDown /></button>
    {open && <div ref={panel} className="st-popover st-tenant-menu" popover="auto" role="dialog" aria-label="Tenant scope" onToggle={event=>{if(event.newState==="closed")setOpen(false);}}>
      <div className="st-tenant-search"><label className="st-search"><FiSearch /><input type="search" value={query} maxLength={200} onChange={event=>{setQuery(event.target.value);setPage(0);}} placeholder="Search accounts" aria-label="Search tenants" /></label><button type="button" className="st-icon-button" aria-label="Close tenant picker" onClick={close}><FiX /></button></div>
      <button className={`st-tenant-all ${draft===null?"is-active":""}`} role="checkbox" aria-checked={draft===null} onClick={()=>setDraft(null)}><FiHome /><strong>{allLabel}</strong>{draft===null && <FiCheck />}</button>
      <div ref={list} className="st-tenant-options" aria-busy={loading}>{rows.map(tenant=><label key={tenant.id}><input type="checkbox" checked={draft?.includes(tenant.id) ?? false} disabled={Boolean(draft && draft.length>=1000 && !draft.includes(tenant.id))} onChange={event=>{const checked=event.target.checked;setDraft(current=>checked?[...(current ?? []),tenant.id]:(current ?? []).filter(id=>id!==tenant.id));}} /><span>{tenant.name}</span></label>)}{loading?<p role="status">{rows.length?"Loading more accounts…":"Loading accounts…"}</p>:result.error?<p className="st-error" role="alert">{result.error} <button className="st-button st-small" onClick={()=>{setPage(0);setRevision(value=>value+1);}}>Retry</button></p>:!rows.length?<p className="st-muted">No accounts match this search.</p>:null}<div ref={sentinel} style={{height:1}} aria-hidden="true" /></div>
      <footer><button className="st-button st-small" onClick={()=>setDraft([])}>Clear</button>{draft!==null&&<small>{draft.length} selected</small>}<button className="st-button st-primary st-small" onClick={()=>{setScope(draft);close();}}>Apply</button></footer>
    </div>}
  </div>;
}
