import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import integrity from '../tools/windows-desktop-shell/integrity.cjs';

test('portable payload gate accepts exact bytes and refuses damage or missing/extra files', () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(),'pos-payload-'));
  const folder = path.join(root,'dist');
  const item = path.join(folder,'index.html');
  const content = '<main>POS snapshot</main>';
  const manifest = {version:1,files:[{path:'dist/index.html',size:Buffer.byteLength(content),
    sha256:createHash('sha256').update(content).digest('hex')}]};
  try {
    fs.mkdirSync(folder);
    fs.writeFileSync(item,content);
    assert.equal(integrity.verifyPortablePayload(root,manifest),true);
    fs.writeFileSync(item,content.replace('snapshot','modified'));
    assert.equal(integrity.verifyPortablePayload(root,manifest),false);
    fs.unlinkSync(item);
    assert.equal(integrity.verifyPortablePayload(root,manifest),false);
    fs.writeFileSync(item,content);
    const extra = path.join(folder,'unexpected.txt');
    fs.writeFileSync(extra,'Synthetic stray file');
    assert.equal(integrity.verifyPortablePayload(root,manifest),false);
    fs.unlinkSync(extra);
    assert.equal(integrity.verifyPortablePayload(root,manifest),true);
  } finally { fs.rmSync(root,{recursive:true,force:true}); }
});
