import express from 'express';
import {createHash,randomUUID} from 'node:crypto';
import {db,writeAuditLog} from './db.ts';
import {requireAuth,requireRole,type AuthenticatedRequest} from './auth.ts';
import {SUPPLIER_FILE_MAX_BYTES,SUPPLIER_FILE_TYPES,supplierFileFormat} from '../shared/supplierDocuments.ts';

export const supplierDocumentsRouter=express.Router();
supplierDocumentsRouter.use(requireAuth,requireRole(['admin','manager']),(req,res,next)=>{
  res.setHeader('Cache-Control','no-store');
  next();
});

function supplierKey(value: unknown) {
  const name = typeof value === 'string' ? value.trim() : '';
  return name.length > 0 && name.length <= 200 ? name.toLowerCase() : null;
}
const summary = 'id,name,kind,byte_count AS size,created_at AS createdAt';

supplierDocumentsRouter.get('/',(req,res)=>{
  const key = supplierKey(req.query.supplier);
  if (!key) return res.status(400).json({error:'Choose a supplier.'});
  return res.json({files:db.prepare('SELECT '+summary+' FROM supplier_documents WHERE supplier_key=? ORDER BY created_at DESC,id').all(key)});
});

supplierDocumentsRouter.post('/',(req: AuthenticatedRequest,res)=>{
  const {supplier,name,kind,base64} = req.body ?? {};
  const key = supplierKey(supplier);
  if (!key || typeof name !== 'string' || !SUPPLIER_FILE_TYPES.includes(kind) ||
      typeof base64 !== 'string' || base64.length > Math.ceil(SUPPLIER_FILE_MAX_BYTES/3)*4 ||
      !/^[A-Za-z0-9+/]+={0,2}$/.test(base64)) {
    return res.status(400).json({error:'Choose a supplier and a PDF, JPEG, or PNG up to 1 MB.'});
  }
  const bytes=Buffer.from(base64,'base64');
  if (bytes.toString('base64')!==base64 || !supplierFileFormat(name,bytes)) {
    return res.status(400).json({error:'The file name, size, or format is not supported.'});
  }
  const digest=createHash('sha256').update(bytes).digest('hex');
  const result=db.transaction(()=>{
    const active=db.prepare("SELECT DISTINCT supplier FROM inventory_items WHERE archived_at IS NULL AND supplier<>''").all() as {supplier:string}[];
    if (!active.some(row=>supplierKey(row.supplier)===key)) return {status:404,error:'Supplier is not assigned to active inventory.'};
    const existing=db.prepare('SELECT '+summary+' FROM supplier_documents WHERE supplier_key=? AND kind=? AND digest=?').get(key,kind,digest);
    if (existing) return {status:200,file:existing};
    const count=(db.prepare('SELECT COUNT(*) AS n FROM supplier_documents WHERE supplier_key=?').get(key) as {n:number}).n;
    const used=(db.prepare('SELECT COALESCE(SUM(byte_count),0) AS n FROM supplier_documents').get() as {n:number}).n;
    if (count>=15 || used+bytes.length>24*SUPPLIER_FILE_MAX_BYTES) return {status:409,error:'Supplier document storage is full. Remove an unneeded file first.'};
    const id=randomUUID(),createdAt=new Date().toISOString();
    db.prepare('INSERT INTO supplier_documents(id,supplier_key,name,kind,digest,byte_count,file_bytes,created_at) VALUES (?,?,?,?,?,?,?,?)')
      .run(id,key,name,kind,digest,bytes.length,bytes,createdAt);
    writeAuditLog(req.authUser!.id,req.authUser!.fullName,'SUPPLIER_DOCUMENT_ADDED','supplier_document',id,'Added a supplier attachment.');
    return {status:201,file:{id,name,kind,size:bytes.length,createdAt}};
  }).immediate();
  return res.status(result.status).json(result.file ?? {error:result.error});
});

supplierDocumentsRouter.get('/:id/download',(req,res)=>{
  const row=db.prepare('SELECT name,file_bytes FROM supplier_documents WHERE id=?').get(req.params.id) as {name:string;file_bytes:Buffer}|undefined;
  if (!row) return res.status(404).json({error:'Document not found.'});
  res.attachment(row.name);
  res.setHeader('Content-Type','application/octet-stream');
  res.setHeader('X-Content-Type-Options','nosniff');
  return res.send(row.file_bytes);
});

supplierDocumentsRouter.delete('/:id',(req: AuthenticatedRequest,res)=>{
  const removed=db.transaction(()=>{
    const change=db.prepare('DELETE FROM supplier_documents WHERE id=?').run(req.params.id);
    if (!change.changes) return false;
    writeAuditLog(req.authUser!.id,req.authUser!.fullName,'SUPPLIER_DOCUMENT_REMOVED','supplier_document',String(req.params.id),'Removed a supplier attachment.');
    return true;
  }).immediate();
  return removed ? res.json({removed:true}) : res.status(404).json({error:'Document not found.'});
});
