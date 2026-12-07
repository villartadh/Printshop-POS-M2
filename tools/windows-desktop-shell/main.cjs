'use strict';
const {app, BrowserWindow, dialog, session} = require('electron');
const {fork} = require('node:child_process');
const {join} = require('node:path');
const {writeFileSync,existsSync} = require('node:fs');
const {verifyPortablePayload} = require('./integrity.cjs');
const smoke = process.argv.includes('--pos-m2-smoke');
const {sidecarEnvironment, pairingStartupProblem, origin, webPreferences, protectWindow, configureDesktopChrome} = require('./policy.cjs');
let child, mainWindow, closing = false, forceQuit = false;
if (!app.requestSingleInstanceLock()) app.exit(0);
else {
  app.on('second-instance', () => {
    if (mainWindow && !mainWindow.isDestroyed()) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.focus();
    }
  });
  app.on('window-all-closed', () => app.quit());
  app.on('before-quit', event => {
    if (forceQuit || !child) return;
    event.preventDefault();
    if (closing) return;
    closing = true;
    if (child.connected) child.send({type:'stop'}, () => {});
    const timer = setTimeout(() => child?.kill(), 8000);
    timer.unref();
  });
  app.whenReady().then(() => {
    const base = process.env.LOCALAPPDATA;
    if (process.platform !== 'win32' || !base) throw Error('Windows local app data is unavailable.');
    const home = join(base, smoke ? 'Printshop POS Desktop Smoke' : 'Printshop POS Desktop Preview');
    const source = join(process.resourcesPath, 'pos');
    let packageIntact = false;
    try { packageIntact = verifyPortablePayload(source, require('./payload-integrity.json')); }
    catch { /* Missing or unreadable package data prevents starting the sidecar. */ }
    if (!packageIntact) {
      if (!smoke) dialog.showErrorBox('Printshop POS', 'The program files are missing, changed, or unreadable. Extract a fresh verified copy. Your POS data has not been changed.');
      app.exit(1);
      return;
    }
    session.defaultSession.setPermissionRequestHandler((_contents, _permission, callback) => callback(false));
    session.defaultSession.setPermissionCheckHandler(() => false);
    let env;
    try { env = sidecarEnvironment(process.env, {smoke}); }
    catch {
      if (!smoke) dialog.showErrorBox('Printshop POS', 'Android pairing setup is incomplete or invalid. Verify the HTTPS settings, or turn off pairing to launch locally.');
      app.exit(1);
      return;
    }
    const pairingProblem = pairingStartupProblem(env);
    if (pairingProblem) {
      dialog.showErrorBox('Printshop POS Android pairing', pairingProblem + ' To use POS without pairing, start the EXE without pairing enabled.');
      app.exit(1);
      return;
    }
    child = fork(join(source, 'scripts', 'windows', 'desktop-sidecar.mjs'), [home], {
      execPath: join(source, 'runtime', 'node.exe'), cwd: source, windowsHide: true, stdio: ['ignore', 'ignore', 'ignore', 'ipc'], env,
    });
    let ready = false;
    let failed = false;
    function fail() {
      if (failed || closing) return;
      failed = true;
      if (!smoke) dialog.showErrorBox('Printshop POS', env.POS_HTTPS_ORIGIN
        ? 'Could not start the paired preview. Close other POS instances and check that the selected Windows network address is assigned and the HTTPS port is available.'
        : 'Could not start the desktop preview. Close any other POS instance and try again.');
      app.quit();
    }
    const startTimeout = setTimeout(fail, 25000);
    startTimeout.unref();
    child.once('error', () => { child = undefined; clearTimeout(startTimeout); forceQuit = true; if (closing) app.quit(); else fail(); });
    child.once('exit', () => {
      child = undefined;
      clearTimeout(startTimeout);
      forceQuit = true;
      if (!closing) fail();
      else app.quit();
    });
    child.on('message', message => {
      if (closing || ready || message?.type !== 'ready' || message.origin !== origin) return;
      ready = true;
      clearTimeout(startTimeout);
      mainWindow = new BrowserWindow({width:1280, height:850, minWidth:900, minHeight:600, show:false, autoHideMenuBar:true, webPreferences});
      configureDesktopChrome(mainWindow);
      protectWindow(mainWindow.webContents);
      mainWindow.once('ready-to-show', () => mainWindow.show());
      mainWindow.loadURL(origin).then(async () => {
        if (!smoke) return;
        for (let attempt = 0; attempt < 20; attempt++) {
          const state = await mainWindow.webContents.executeJavaScript(
            '({mounted: Boolean(document.querySelector("#root")?.childElementCount), nodeHidden: typeof window.process === "undefined"})');
          if (state.mounted && state.nodeHidden && existsSync(join(home, 'data', 'printshop-pos.db'))) {
            const menuHidden = !mainWindow.isMenuBarVisible() && mainWindow.isMenuBarAutoHide();
            const nativeControls = mainWindow.isMinimizable() && mainWindow.isMaximizable() && mainWindow.isClosable();
            if (!menuHidden || !nativeControls || mainWindow.isFullScreen()) throw Error('Unexpected desktop window chrome');
            writeFileSync(join(home, 'desktop-smoke.json'), JSON.stringify({origin, mounted:true,nodeHidden:true,database:true,menuHidden,nativeControls}), {flag:'wx'});
            app.quit();return;
          }
          await new Promise(resolve => setTimeout(resolve,250));
        }
        throw Error('Desktop renderer did not mount securely.');
      }).catch(fail);
    });
  }).catch(() => { if(!smoke)dialog.showErrorBox('Printshop POS', 'Could not open the desktop preview.'); app.exit(1); });
}
