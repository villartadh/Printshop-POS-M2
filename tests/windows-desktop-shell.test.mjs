import test from 'node:test';
import assert from 'node:assert/strict';
import {EventEmitter} from 'node:events';
import policy from '../tools/windows-desktop-shell/policy.cjs';
const {origin,isPosUrl,protectWindow,webPreferences}=policy;
test('desktop window is isolated and navigation is restricted to the POS listener',()=>{
  assert.equal(isPosUrl(origin+'/settings'),true);
  for(const url of ['https://example.com','file:///C:/data','http://localhost:3000','http://127.0.0.1:3001','http://user@127.0.0.1:3000','about:blank'])assert.equal(isPosUrl(url),false,url);
  assert.deepEqual(webPreferences,{sandbox:true,contextIsolation:true,nodeIntegration:false,webviewTag:false});
  const c=new EventEmitter();c.setWindowOpenHandler=fn=>c.open=fn;protectWindow(c);
  let prevented=0;const e={preventDefault(){prevented++;}};
  for(const event of ['will-navigate','will-redirect','will-frame-navigate']){
    c.emit(event,e,{url:'https://example.com'});c.emit(event,e,origin+'/receipt');
  }
  assert.equal(prevented,3);
  assert.equal(c.open({url:'https://example.com'}).action,'deny');
  assert.equal(c.open({url:'about:blank'}).action,'allow');
  const receipt = new EventEmitter();receipt.setWindowOpenHandler=fn=>receipt.open=fn;
  c.emit('did-create-window',{webContents:receipt});
  assert.equal(receipt.open({url:'about:blank'}).action,'deny');
  receipt.emit('will-navigate',e,'file:///C:/data');
  receipt.emit('will-navigate',e,'about:blank');
  assert.equal(prevented,4);
});
