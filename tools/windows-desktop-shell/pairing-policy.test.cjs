'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const {sidecarEnvironment, origin, isPosUrl, configureDesktopChrome} = require('./policy.cjs');
const tls = {POS_HTTPS_ORIGIN:'https://pos.example.test:3443', POS_HTTPS_BIND:'192.0.2.10',
  POS_HTTPS_CERT:'C:\\POS TLS\\cert.pem', POS_HTTPS_KEY:'C:\\POS TLS\\key.pem'};
const opt = {POS_DESKTOP_PAIRING:'1', Path:'trusted', NODE_OPTIONS:'not passed', POS_DATA_DIR:'not passed', ...tls};
test('desktop remains local-only by default and in ordinary smoke mode', () => {
  assert.deepEqual(sidecarEnvironment({...opt, POS_DESKTOP_PAIRING:'0'}), {Path:'trusted'});
  assert.deepEqual(sidecarEnvironment(opt, {smoke:true}), {Path:'trusted'});
  assert.equal(origin,'http://127.0.0.1:3000');
  assert.equal(isPosUrl(tls.POS_HTTPS_ORIGIN),false);
});
test('explicit opt-in passes only four HTTPS fields plus standard Windows variables', () => {
  assert.deepEqual(sidecarEnvironment(opt), {Path:'trusted', ...tls});
});
test('partial, noncanonical and broad-bind configurations fail closed', () => {
  for (const override of [{POS_HTTPS_KEY:''},{POS_HTTPS_CERT:'  '},{POS_HTTPS_ORIGIN:'http://pos.example.test'},
    {POS_HTTPS_ORIGIN:'https://pos.example.test/path'},{POS_HTTPS_ORIGIN:'https://user@pos.example.test'},
    {POS_HTTPS_ORIGIN:'https://pos.example.test:3000'},{POS_HTTPS_ORIGIN:'https://pos.example.test:0'},
    {POS_HTTPS_BIND:'0.0.0.0'},{POS_HTTPS_BIND:'::'},{POS_HTTPS_BIND:'0:0:0:0:0:0:0:0'},
    {POS_HTTPS_BIND:'::ffff:0.0.0.0'},{POS_HTTPS_BIND:'localhost'}]) {
    assert.throws(() => sidecarEnvironment({...opt, ...override}));
  }
  assert.equal(sidecarEnvironment({...opt, POS_HTTPS_BIND:'::1'}).POS_HTTPS_BIND,'::1');
});

test('normal window hides the menu and plain F11 toggles fullscreen exactly once per press', () => {
  const {EventEmitter} = require('node:events');
  const window = new EventEmitter();
  window.webContents = new EventEmitter();
  const menu = [], fullscreen = [];
  let active = false, intercepted = 0;
  window.setMenuBarVisibility = value => menu.push(value);
  window.isFullScreen = () => active;
  window.setFullScreen = value => {
    fullscreen.push(value);
    active = value;
    if (!value) window.emit('leave-full-screen');
  };
  const event = {preventDefault: () => { intercepted++; }};
  const input = details => window.webContents.emit('before-input-event', event, {key:'F11', type:'keyDown', ...details});
  configureDesktopChrome(window);
  assert.deepEqual(menu,[false]);
  input({key:'Alt'});
  input({control:true});
  input({key:'F12'});
  assert.equal(intercepted,0);
  input({});
  input({isAutoRepeat:true});
  input({type:'keyUp'});
  input({});
  assert.equal(intercepted,4);
  assert.deepEqual(fullscreen,[true,false]);
  assert.deepEqual(menu,[false,false]);
});
