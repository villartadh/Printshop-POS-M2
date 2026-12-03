'use strict';

const {isIP} = require('node:net');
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
module.exports = {sidecarEnvironment, origin, isPosUrl, webPreferences, protectWindow, configureDesktopChrome};
