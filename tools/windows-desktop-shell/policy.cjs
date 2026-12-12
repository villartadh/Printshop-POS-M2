'use strict';

const {isIP} = require('node:net');
const {openSync, fstatSync, readSync, closeSync} = require('node:fs');
const {win32} = require('node:path');
const {X509Certificate, createPrivateKey} = require('node:crypto');
const tlsKeys = ['POS_HTTPS_ORIGIN', 'POS_HTTPS_BIND', 'POS_HTTPS_CERT', 'POS_HTTPS_KEY'];
function sidecarEnvironment(parent, {smoke = false} = {}) {
  const result = Object.fromEntries(Object.entries(parent)
    .filter(([key]) => /^(SystemRoot|WINDIR|TEMP|TMP|LOCALAPPDATA|USERPROFILE|PATH)$/i.test(key)));
  if (smoke || parent.POS_DESKTOP_PAIRING !== '1') return result;
  const [configuredOrigin, bind, cert, key] = tlsKeys.map(name => parent[name]);
  if (![configuredOrigin, bind, cert, key].every(value => typeof value === 'string' && value.trim() === value && value.length > 0))
    throw Error('Incomplete desktop pairing configuration');
  const url = new URL(configuredOrigin);
  const family = isIP(bind);
  if (url.protocol !== 'https:' || url.origin !== configuredOrigin || !family || bind === '0.0.0.0' ||
      (family === 6 && ['[::]', '[::ffff:0:0]'].includes(new URL('https://[' + bind + ']').hostname)) ||
      url.port === '0' || url.port === '3000') throw Error('Invalid desktop pairing configuration');
  for (const name of tlsKeys) result[name] = parent[name];
  return result;
}

function readPairingPem(path) {
  const file = openSync(path, 'r');
  try {
    const info = fstatSync(file);
    if (!info.isFile() || info.size < 1 || info.size > 256 * 1024) throw Error('Invalid PEM file size');
    const data = Buffer.alloc(info.size);
    if (readSync(file, data, 0, data.length, 0) !== data.length) throw Error('Incomplete PEM read');
    return data;
  } finally { closeSync(file); }
}

// Only show known, actionable messages. Never display file contents or paths.
function pairingStartupProblem(env, inspect = {read: readPairingPem, Certificate: X509Certificate, key: createPrivateKey, now: Date.now}) {
  if (!env.POS_HTTPS_ORIGIN) return null;
  const names = ['POS_HTTPS_CERT', 'POS_HTTPS_KEY'];
  const pem = {};
  for (const name of names) {
    const value = env[name];
    if (typeof value !== 'string' || !/^[a-z]:[\\/]/i.test(value) || !win32.isAbsolute(value) || value.includes(':', 2)) {
      return `${name} must be a full path to a local PEM file on this PC.`;
    }
    try { pem[name] = inspect.read(value); }
    catch { return `Could not read ${name}. Check that the file exists and is readable.`; }
  }
  let certificate;
  try { certificate = new inspect.Certificate(pem.POS_HTTPS_CERT); }
  catch { return 'The certificate file is not a readable PEM certificate.'; }
  const now = inspect.now();
  const start = Date.parse(certificate.validFrom);
  const end = Date.parse(certificate.validTo);
  if (!Number.isFinite(start) || !Number.isFinite(end) || now < start || now > end) {
    return 'The certificate is expired or not yet valid. Check its dates and the Windows clock.';
  }
  const host = new URL(env.POS_HTTPS_ORIGIN).hostname.replace(/^\[|\]$/g, '');
  const matches = isIP(host) ? certificate.checkIP(host) : certificate.checkHost(host, {subject:'never'});
  if (!matches) return 'The certificate must list the same host as the Android HTTPS address.';
  try {
    if (!certificate.checkPrivateKey(inspect.key(pem.POS_HTTPS_KEY))) {
      return 'The certificate and private key do not match. Select a matching pair.';
    }
  } catch { return 'The private key is not a readable, unencrypted PEM key.'; }
  return null;
}

const origin = 'http://127.0.0.1:3000';
function isPosUrl(value) {
  try {
    const url = new URL(value);
    return url.origin === origin && !url.username && !url.password;
  } catch { return false; }
}
const webPreferences = Object.freeze({
  sandbox: true, contextIsolation: true, nodeIntegration: false, webviewTag: false,
});
function protectWindow(contents, receipt = false) {
  const accepts = value => isPosUrl(value) || (receipt && value === 'about:blank');
  for (const event of ['will-navigate', 'will-redirect', 'will-frame-navigate']) {
    contents.on(event, (e, where) => {
      if (!accepts(typeof where === 'string' ? where : (where?.url ?? e.url))) e.preventDefault();
    });
  }
  contents.setWindowOpenHandler(({url}) =>
    !receipt && url === 'about:blank' ? {
      action: 'allow', overrideBrowserWindowOptions: {title: 'Printshop POS receipt preview', webPreferences},
    } : {action: 'deny'});
  if (!receipt) contents.on('did-create-window', window => protectWindow(window.webContents, true));
}
function configureDesktopChrome(window) {
  // Hide the menu in normal use; Alt still reveals the native menu.
  window.setMenuBarVisibility(false);
  window.on('leave-full-screen', () => window.setMenuBarVisibility(false));
  window.webContents.on('before-input-event', (event, input) => {
    if (input.key !== 'F11' || input.alt || input.control || input.meta || input.shift || input.isComposing) return;
    event.preventDefault();
    if (input.type === 'keyDown' && !input.isAutoRepeat) window.setFullScreen(!window.isFullScreen());
  });
}
// Electron supplies the top-level WebContents even for subframe requests.
function isPosCameraRequest(contents, mainContents, permission, details, smoke = false) {
  return !smoke && !!mainContents && contents === mainContents && permission === 'media' &&
    details?.isMainFrame === true && isPosUrl(contents.getURL()) &&
    isPosUrl(details.requestingUrl) && Array.isArray(details.mediaTypes) &&
    details.mediaTypes.length === 1 && details.mediaTypes[0] === 'video';
}
module.exports = {isPosCameraRequest, sidecarEnvironment, pairingStartupProblem, origin, isPosUrl, webPreferences, protectWindow, configureDesktopChrome};
