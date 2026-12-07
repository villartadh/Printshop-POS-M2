import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {maintainPreview} from '../scripts/windows/preview-maintenance.mjs';

test('preview maintenance refuses ambiguous paths, journal companions, and the active database',async t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'pos-preview-maintenance-'));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const data=path.join(home,'data');
  await assert.rejects(maintainPreview(home,'backup','relative.db'),/local .db file/);
  await assert.rejects(maintainPreview(home,'backup',path.join(home,'backup.db')),/No saved preview/);
  assert.equal(fs.existsSync(data),false);
  fs.mkdirSync(data);
  const live=path.join(data,'printshop-pos.db');
  fs.writeFileSync(live,'fixture');
  await assert.rejects(maintainPreview(home,'restore',live),/active database/);
  const backup=path.join(home,'backup.db');
  fs.writeFileSync(backup,'fixture');
  fs.writeFileSync(backup+'-wal','journal');
  await assert.rejects(maintainPreview(home,'restore',backup),/journal files/);
  assert.equal(fs.readFileSync(live,'utf8'),'fixture');
});
