import React, {useEffect,useRef,useState} from 'react';
import {apiRequest,getMemoryToken} from '../../services/apiClient.ts';
import {SUPPLIER_FILE_MAX_BYTES,SUPPLIER_FILE_TYPES,type SupplierFile,type SupplierFileType} from '../../shared/supplierDocuments.ts';
import {Button} from '../ui/Primitives.tsx';
import {Modal} from '../ui/Overlays.tsx';

export function SupplierDocuments({supplier,onClose}:{supplier:string;onClose:()=>void}) {
  const [files,setFiles]=useState<SupplierFile[]|null>(null);
  const [kind,setKind]=useState<SupplierFileType>('quotation');
  const [filter,setFilter]=useState<SupplierFileType|'all'>('all');
  const [confirm,setConfirm]=useState<string|null>(null);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [reload,setReload]=useState(0);
  const input=useRef<HTMLInputElement>(null);
  const pending=useRef(false);

  useEffect(()=>{
    let current=true;
    apiRequest<{files:SupplierFile[]}>('/api/supplier-documents?supplier='+encodeURIComponent(supplier))
      .then(value=>{if(current)setFiles(value.files);})
      .catch(reason=>{if(current)setError(reason instanceof Error?reason.message:'Unable to load supplier documents.');});
    return ()=>{current=false;};
  },[supplier,reload]);

  async function act(task:()=>Promise<void>) {
    if(pending.current)return;
    pending.current=true;
    setBusy(true); setError('');
    try { await task(); }
    catch(reason) { setError(reason instanceof Error?reason.message:'Document operation failed.'); }
    finally { pending.current=false; setBusy(false); }
  }
  function upload(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void act(async()=>{
      const file=input.current?.files?.[0];
      if(!file || file.size>SUPPLIER_FILE_MAX_BYTES) throw new Error('Choose a PDF, JPEG, or PNG up to 1 MB.');
      const base64=await new Promise<string>((resolve,reject)=>{
        const reader=new FileReader();
        reader.onload=()=>resolve(String(reader.result).split(',')[1] ?? '');
        reader.onerror=()=>reject(new Error('Unable to read the selected file.'));
        reader.readAsDataURL(file);
      });
      await apiRequest('/api/supplier-documents',{method:'POST',body:JSON.stringify({supplier,name:file.name,kind,base64})});
      if(input.current)input.current.value='';
      setFilter('all');setReload(n=>n+1);
    });
  }
  function download(file:SupplierFile) {
    void act(async()=>{
      const token=getMemoryToken();
      const response=await fetch('/api/supplier-documents/'+encodeURIComponent(file.id)+'/download',{
        headers:{Authorization:'Bearer '+token},cache:'no-store',
      });
      if(!response.ok)throw new Error('Unable to download the supplier document.');
      const url=URL.createObjectURL(await response.blob());
      const anchor=document.createElement('a');
      anchor.href=url;anchor.download=file.name;
      document.body.appendChild(anchor);
      try {anchor.click();} finally {anchor.remove();window.setTimeout(()=>URL.revokeObjectURL(url),30_000);}
    });
  }
  function remove(file:SupplierFile) {
    void act(async()=>{
      await apiRequest('/api/supplier-documents/'+encodeURIComponent(file.id),{method:'DELETE'});
      setConfirm(null);setReload(n=>n+1);
    });
  }
  const displayed=(files??[]).filter(f=>filter==='all'||f.kind===filter);
  const label=(value:string)=>value[0].toUpperCase()+value.slice(1);
  return <Modal open onClose={()=>{if(!pending.current)onClose();}} title="Supplier documents" subtitle={supplier} maxWidth="lg">
    <form aria-label="Add supplier document" onSubmit={upload} className="space-y-2">
      <p>PDF, JPEG, or PNG up to 1 MB. Use trusted files only.</p>
      <label className="block">Document type <select value={kind} disabled={busy} onChange={e=>setKind(e.target.value as SupplierFileType)}>
        {SUPPLIER_FILE_TYPES.map(value=><option key={value} value={value}>{label(value)}</option>)}
      </select></label>
      <label className="block">Supplier document file <input ref={input} type="file" required disabled={busy} accept=".pdf,.png,.jpg,.jpeg" /></label>
      <Button type="submit" size="sm" disabled={busy}>Upload document</Button>
    </form>
    {error && <p role="alert">{error} <Button size="sm" variant="outline" onClick={()=>{setError('');setReload(n=>n+1);}}>Reload documents</Button></p>}
    <label className="block mt-3">Filter documents <select value={filter} onChange={e=>setFilter(e.target.value as SupplierFileType|'all')}>
      <option value="all">All types</option>
      {SUPPLIER_FILE_TYPES.map(value=><option key={value} value={value}>{label(value)}</option>)}
    </select></label>
    {!files&&!error&&<p>Loading documents…</p>}
    {files&&displayed.length===0&&<p>No matching supplier documents.</p>}
    <ul>{displayed.map(file=><li key={file.id} className="border-b py-2">
      <p className="break-all">{file.name} · {label(file.kind)}</p>
      <div className="flex flex-wrap gap-2">
        <Button type="button" size="sm" variant="outline" disabled={busy} onClick={()=>download(file)}>Download {file.name}</Button>
        {confirm===file.id ? <>
          <Button type="button" size="sm" variant="danger" disabled={busy} onClick={()=>remove(file)}>Confirm removal</Button>
          <Button type="button" size="sm" variant="outline" disabled={busy} onClick={()=>setConfirm(null)}>Keep document</Button>
        </> : <Button type="button" size="sm" variant="outline" disabled={busy} onClick={()=>setConfirm(file.id)}>Remove {file.name}</Button>}
      </div>
    </li>)}</ul>
  </Modal>;
}
