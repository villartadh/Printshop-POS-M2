'use strict';
const {app, BrowserWindow, dialog, session} = require('electron');
const {fork, execFile} = require('node:child_process');
const {promisify} = require('node:util');
const exec = promisify(execFile);
const {join} = require('node:path');
const {writeFileSync,existsSync} = require('node:fs');
const {verifyPortablePayload} = require('./integrity.cjs');
const smoke = process.argv.includes('--pos-m2-smoke');
const maintenance = process.argv.includes('--pos-m2-maintenance');
// Acceptance uses Chromium's synthetic devices, never the runner's camera or mic.
if (smoke) app.commandLine.appendSwitch('use-fake-device-for-media-stream');
const {sidecarEnvironment, pairingStartupProblem, origin, isPosCameraRequest, webPreferences, protectWindow, configureDesktopChrome} = require('./policy.cjs');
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
  app.whenReady().then(async () => {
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
    if (maintenance) {
      if (smoke) { app.exit(1); return; }
      await maintain(home, source);
      app.exit(0);
      return;
    }
    // Never pregrant camera access. Each eligible request needs a native opt-in.
    session.defaultSession.setPermissionCheckHandler(() => false);
    let cameraPromptOpen = false;
    let mediaDeniedInSmoke = 0;
    session.defaultSession.setPermissionRequestHandler((contents, permission, callback, details) => {
      const window = mainWindow;
      if (smoke && permission === 'media' && window && contents === window.webContents) mediaDeniedInSmoke++;
      if (!window || window.isDestroyed() || cameraPromptOpen ||
          !isPosCameraRequest(contents, window.webContents, permission, details, smoke)) return callback(false);
      cameraPromptOpen = true;
      const requestingPage = contents.getURL();
      void dialog.showMessageBox(window, {
        type: 'question', title: 'Printshop POS camera', message: 'Use the camera to read a QR code?',
        detail: 'Only video is used. Frames are read locally and not saved.',
        buttons: ['Not now', 'Use camera'], defaultId: 0, cancelId: 0, noLink: true,
      }).then(({response}) => {
        const stillAllowed = response === 1 && !window.isDestroyed() && !contents.isDestroyed() && mainWindow === window &&
          contents.getURL() === requestingPage &&
          isPosCameraRequest(contents, window.webContents, permission, details, smoke);
        callback(stillAllowed);
      }, () => callback(false)).finally(() => { cameraPromptOpen = false; });
    });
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
            const media = await mainWindow.webContents.executeJavaScript(`(async () => {
              if (!navigator.mediaDevices?.getUserMedia) return ['unavailable'];
              const outcomes = [];
              for (const constraints of [{video:true,audio:false}, {video:false,audio:true}]) {
                try {
                  const stream = await navigator.mediaDevices.getUserMedia(constraints);
                  stream.getTracks().forEach(track => track.stop());
                  outcomes.push('unexpected-grant');
                } catch (error) { outcomes.push(error.name); }
              }
              return outcomes;
            })()`);
            const noMediaPregrant = media.length === 2 && media.every(result => result === 'NotAllowedError') && mediaDeniedInSmoke >= 2;
            if (!noMediaPregrant) throw Error('Packaged smoke unexpectedly granted media or did not exercise the permission boundary');
            writeFileSync(join(home, 'desktop-smoke.json'), JSON.stringify({origin, mounted:true,nodeHidden:true,database:true,menuHidden,nativeControls,noMediaPregrant}), {flag:'wx'});
            app.quit();return;
          }
          await new Promise(resolve => setTimeout(resolve,250));
        }
        throw Error('Desktop renderer did not mount securely.');
      }).catch(fail);
    });
  }).catch(() => { if(!smoke)dialog.showErrorBox('Printshop POS', 'Could not open the desktop preview.'); app.exit(1); });
}

async function maintain(home, source) {
  const {response} = await dialog.showMessageBox({
    type:'info', title:'POS Preview Backup and Restore',
    message:'Manage the Windows desktop preview database',
    detail:'Close POS and finish any active shift before restoring. Backups contain private records and are not encrypted. Keep them in a restricted folder. This does not back up Android.',
    buttons:['Cancel','Create backup','Restore backup'], defaultId:0, cancelId:0,
  });
  if (!response) return;
  const restore = response===2;
  const filters=[{name:'Printshop POS database',extensions:['db']}];
  const picker = restore
    ? await dialog.showOpenDialog({title:'Choose a verified preview backup',properties:['openFile'],filters})
    : await dialog.showSaveDialog({title:'Save a verified preview backup',
      defaultPath:join(app.getPath('documents'), 'Printshop-POS-Preview-'+new Date().toISOString().replace(/[:.]/g,'-')+'.db'),filters});
  const selected=restore ? picker.filePaths[0] : picker.filePath;
  if (picker.canceled || !selected) return;
  if (restore) {
    const approval=await dialog.showMessageBox({
      type:'warning', title:'Replace Windows preview records?',
      message:'Restore the selected backup into the Windows POS preview?',
      detail:'This replaces the current sales, stock and customer records. Records added after the backup will not be in the restored database. The current database is saved in the preview recovery folder first.',
      buttons:['Cancel','Replace preview records'], defaultId:0, cancelId:0,
    });
    if (approval.response!==1) return;
  }
  try {
    await exec(join(source,'runtime','node.exe'),
      [join(source,'scripts','windows','preview-maintenance.mjs'),home,restore?'restore':'backup',selected],
      {cwd:source,windowsHide:true,env:sidecarEnvironment(process.env,{smoke:true})});
  } catch(error) {
    const reason=String(error.stderr||'');
    const detail=/already active|already in use|EADDRINUSE|still running/.test(reason)
      ? 'Close every POS window and try again.'
      : /Close all cashier shifts/.test(reason) ? 'Finish all open cashier shifts, close POS, and try again.'
      : /overwrite/.test(reason) ? 'Choose a new name. An existing backup will not be overwritten.'
      : /No saved preview database/.test(reason) ? 'Open and close the Windows POS preview once, then try again.'
      : restore ? 'Choose a complete POS backup with no adjacent journal files. Keep your original files for recovery.'
      : 'Choose a writable local folder with space for the backup.';
    await dialog.showMessageBox({type:'error',title:'POS Preview Backup and Restore',message:'The operation did not complete.',detail});
    return;
  }
  await dialog.showMessageBox({type:'info',title:'POS Preview Backup and Restore',
    message:restore?'Backup restored. Open Printshop POS to review your records.':'Verified backup saved.',
    detail:restore?'If a previous database existed, its verified recovery copy is in the preview data recovery folder.':selected});
}
