"use client";
import { useEffect, useState } from "react";
import SearchableSelect from "./SearchableSelect";
type Account = { id: string; name: string };
export default function AccountPicker({ endpoint, value, onChange, required = false, disabled = false, label = "Parent account", emptyLabel }: { endpoint: string; value: string; onChange: (id: string, name?: string) => void; required?: boolean; disabled?: boolean; label?: string; emptyLabel?: string; compact?: boolean }) {
  const [search, setSearch] = useState(""), [page, setPage] = useState(0);
  const key = `${endpoint}:${search}:${page}`;
  const [result, setResult] = useState<{ key: string; rows: Account[]; total: number; error: string }>({ key: "", rows: [], total: 0, error: "" });
  const [chosen, setChosen] = useState<{ id: string; name: string } | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    const timer = setTimeout(async () => {
      try { const response = await fetch(`${endpoint}?size=20&page=${page}&search=${encodeURIComponent(search)}`, { signal: controller.signal, cache: "no-store" }); const data = await response.json(); if (!response.ok) throw Error(data?.message ?? "Accounts unavailable."); if (!controller.signal.aborted) setResult({ key, rows: data.content, total: data.totalElements, error: "" }); }
      catch (error) { if (!controller.signal.aborted) setResult({ key, rows: [], total: 0, error: error instanceof Error ? error.message : "Accounts unavailable." }); }
    }, 200);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [endpoint, page, search, key]);
  useEffect(() => {
    if (!value) return;
    const controller = new AbortController();
    fetch(`${endpoint}/${encodeURIComponent(value)}`, { signal: controller.signal, cache: "no-store" }).then(async (response) => { if (!response.ok) throw Error(); return response.json(); }).then((row) => { if (!controller.signal.aborted) setChosen({ id: row.id, name: row.name }); }).catch(() => { if (!controller.signal.aborted) setChosen({ id: value, name: "Account unavailable" }); });
    return () => controller.abort();
  }, [endpoint, value]);
  const rows = result.key === key ? result.rows : [], loading = result.key !== key;
  // One searchable combobox everywhere: type to filter, pages of 20 for very large account trees.
    const options=rows.map(row=>({value:row.id,label:row.name}));
    if(value&&!rows.some(row=>row.id===value))options.unshift({value,label:chosen?.id===value?chosen.name:"Loading account…"});
    if(!required)options.unshift({value:"",label:emptyLabel??"No parent (top-level account)"});
    return <SearchableSelect label={label} value={value} required={required} disabled={disabled} placeholder={emptyLabel??"Select account…"} options={options} loading={loading} error={result.key===key?result.error:undefined} onSearch={query=>{setSearch(query);setPage(0);}} onChange={id=>onChange(id,options.find(option=>option.value===id)?.label)} footer={result.key===key&&result.total>20?<div className="st-pagination"><button className="st-button st-small" type="button" disabled={page===0} onClick={()=>setPage(current=>current-1)}>Previous</button><small>{page+1} / {Math.ceil(result.total/20)}</small><button className="st-button st-small" type="button" disabled={(page+1)*20>=result.total} onClick={()=>setPage(current=>current+1)}>Next</button></div>:undefined}/>;
}
