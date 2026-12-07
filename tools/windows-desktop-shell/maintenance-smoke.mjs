import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import {DatabaseSync} from 'node:sqlite';

const [entry, home]=process.argv.slice(2);
assert.equal(path.basename(home),'Printshop POS Desktop Smoke', 'Use the isolated hosted profile');
const live=path.join(home,'data','printshop-pos.db');
assert.ok(fs.existsSync(live));
const folder=fs.mkdtempSync(path.join(path.dirname(home),'fixture-'));
const backup=path.join(folder,'sample.db');
const invoke=(kind,file)=>spawnSync(process.execPath,[entry,home,kind,file],{encoding:'utf8'});
function marker(file, create=false) {
  const db=new DatabaseSync(file,{readOnly:!create});
  try {
    if (create) db.exec('CREATE TABLE preview_backup_probe (id INTEGER); INSERT INTO preview_backup_probe VALUES (42)');
    return Boolean(db.prepare("SELECT 1 FROM sqlite_master WHERE name='preview_backup_probe'").get());
  } finally {db.close();}
}
try {
  let result=invoke('backup',backup);
  assert.equal(result.status,0,result.stderr);
  assert.match(invoke('backup',backup).stderr,/overwrite/i);
  assert.match(invoke('restore',live).stderr,/active database|journal/i);
  assert.equal(marker(live,true),true);
  const corrupt=path.join(folder,'invalid.db');
  fs.writeFileSync(corrupt,'not a database');
  assert.notEqual(invoke('restore',corrupt).status,0);
  assert.equal(marker(live),true);
  result=invoke('restore',backup);
  assert.equal(result.status,0,result.stderr);
  const {ok,previous}=JSON.parse(result.stdout);
  assert.equal(ok,true);
  assert.equal(path.dirname(previous),path.join(home,'data','recovery'));
  assert.equal(marker(previous),true);
  assert.equal(marker(live),false);
  assert.equal(marker(backup),false);
  assert.equal(fs.existsSync(path.join(path.dirname(home),'Printshop POS')),false);
  console.log('POS_PREVIEW_RESTORE_PASS: restored verified backup and preserved pre-restore records');
} finally {fs.rmSync(folder,{recursive:true,force:true});}
