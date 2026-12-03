'use strict';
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
module.exports = {origin, isPosUrl, webPreferences, protectWindow};
