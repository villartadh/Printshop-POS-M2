import fs from 'node:fs';
import path from 'node:path';
import {DatabaseSync} from 'node:sqlite';
import {snapshot} from '../database-maintenance.mjs';
import {acquireControl} from './control.mjs';
import {restoreDistribution} from './lifecycle.mjs';

export async function maintainPreview(home, operation, selected) {
  if (typeof home!=='string' || typeof selected!=='string' || !path.isAbsolute(home) || !path.isAbsolute(selected) ||
      path.extname(selected).toLowerCase() !== '.db') throw Error('Choose a local .db file.');
  if (process.platform==='win32' && !/^[a-z]:[\\/]/i.test(selected)) throw Error('Choose a local drive.');
  const data=path.join(home,'data');
  const live=path.join(data,'printshop-pos.db');
  if (operation==='restore') {
    const input=fs.lstatSync(selected);
    if (!input.isFile() || input.isSymbolicLink() ||
        ['-wal','-shm','-journal'].some(suffix=>fs.existsSync(selected+suffix))) {
      throw Error('Choose a standalone verified backup without SQLite journal files.');
    }
    const actual=fs.realpathSync(selected);
    if (fs.existsSync(live)) {
      const a=fs.statSync(actual,{bigint:true}), b=fs.statSync(live,{bigint:true});
      if ((a.dev===b.dev && a.ino===b.ino) ||
          actual.toLowerCase()===fs.realpathSync(live).toLowerCase()) {
        throw Error('Choose a backup, not the active database.');
      }
    }
    return restoreDistribution(home,actual,{beforeRestore(database) {
      if (!fs.existsSync(database)) return;
      const db=new DatabaseSync(database,{readOnly:true});
      try {
        if (db.prepare("SELECT 1 FROM cashier_shifts WHERE status='open' LIMIT 1").get()) {
          throw Error('Close all cashier shifts before restoring.');
        }
      } finally { db.close(); }
    }});
  }
  if (operation!=='backup') throw Error('Unknown maintenance operation.');
  if (!fs.existsSync(live)) throw Error('No saved preview database was found.');
  const release=await acquireControl(data,()=>{});
  try {
    if (path.basename(selected).toLowerCase()==='printshop-pos.db') throw Error('Choose a distinct backup name.');
    snapshot(live,selected);
    return {};
  }
  finally { await release(); }
}

if (process.argv[1] && path.resolve(process.argv[1])===path.join(import.meta.dirname,'preview-maintenance.mjs')) {
  try {
    const [home,operation,selected]=process.argv.slice(2);
    const result=await maintainPreview(home,operation,selected);
    console.log(JSON.stringify({ok:true,previous:result.previous}));
  } catch(error) {
    console.error(error.message);
    process.exitCode=1;
  }
}
