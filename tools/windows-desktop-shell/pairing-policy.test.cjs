'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const {sidecarEnvironment, pairingStartupProblem, origin, isPosUrl, isPosCameraRequest, configureDesktopChrome} = require('./policy.cjs');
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

test('pairing certificate preflight is opt-in and gives specific, redacted next steps', () => {
  const now = Date.parse('2026-12-03T12:00:00Z');
  const check = (options = {}, env = tls) => {
    const inspect = {
      now: () => now,
      read(path) {
        if (options.unreadable && path === tls.POS_HTTPS_KEY) throw Error('Do not include ' + path);
        return path;
      },
      Certificate: class {
        validFrom = '2026-12-02T00:00:00Z';
        validTo = options.expired ? '2026-12-02T12:00:00Z' : '2026-12-04T00:00:00Z';
        constructor() { if (options.invalidCert) throw Error('Do not include raw PEM'); }
        checkHost(name, policy) { assert.equal(policy.subject, 'never'); return name === 'pos.example.test'; }
        checkIP(ip) { return ip === '192.0.2.10'; }
        checkPrivateKey(key) { return key === tls.POS_HTTPS_KEY && !options.wrongKey; }
      },
      key(value) { if (options.invalidKey) throw Error('Do not include raw key'); return value; },
    };
    return pairingStartupProblem(env, inspect);
  };
  assert.equal(pairingStartupProblem({}, { read() { throw Error('unexpected read'); } }), null);
  assert.equal(check(), null);
  assert.equal(check({}, {...tls, POS_HTTPS_ORIGIN:'https://192.0.2.10:3443'}), null);
  assert.match(check({}, {...tls, POS_HTTPS_CERT:'relative.pem'}), /full path/);
  assert.match(check({unreadable:true}), /^Could not read POS_HTTPS_KEY\./);
  assert.match(check({invalidCert:true}), /readable PEM certificate/);
  assert.match(check({expired:true}), /expired or not yet valid/);
  assert.match(check({}, {...tls, POS_HTTPS_ORIGIN:'https://other.example.test:3443'}), /same host/);
  assert.match(check({wrongKey:true}), /do not match/);
  assert.match(check({invalidKey:true}), /unencrypted PEM key/);
});

test('camera requires the main local POS frame and exactly video', () => {
  const main = {getURL: () => origin + '/'};
  const details = {isMainFrame: true, requestingUrl: origin + '/', mediaTypes: ['video']};
  assert.equal(isPosCameraRequest(main, main, 'media', details), true);
  assert.equal(isPosCameraRequest(main, main, 'media', details, true), false);
  assert.equal(isPosCameraRequest(main, null, 'media', details), false);
  assert.equal(isPosCameraRequest({...main}, main, 'media', details), false);
  assert.equal(isPosCameraRequest(main, main, 'display-capture', details), false);
  assert.equal(isPosCameraRequest(main, main, 'media', {...details,isMainFrame:false}), false);
  assert.equal(isPosCameraRequest(main, main, 'media', {...details,isMainFrame:undefined}), false);
  assert.equal(isPosCameraRequest(main, main, 'media', {...details,requestingUrl:'https://example.invalid'}), false);
  for (const mediaTypes of [undefined, [], ['unknown'], ['audio'], ['audio','video']])
    assert.equal(isPosCameraRequest(main, main, 'media', {...details,mediaTypes}), false);
  main.getURL = () => 'about:blank';
  assert.equal(isPosCameraRequest(main, main, 'media', details), false);
});
