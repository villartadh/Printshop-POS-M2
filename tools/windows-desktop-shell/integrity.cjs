'use strict';
const fs = require('node:fs');
const {join} = require('node:path');
const {createHash} = require('node:crypto');
const fileLimit = 50000;
const packageLimit = 1_000_000_000;
const hashPattern = /^[a-f0-9]{64}$/;
function matches(path, entry, buffer) {
  const fd = fs.openSync(path, 'r');
  try {
    const info = fs.fstatSync(fd);
    if (!info.isFile() || info.size !== entry.size) return false;
    const hash = createHash('sha256');
    let offset = 0;
    while (offset < entry.size) {
      const count = fs.readSync(fd, buffer, 0, Math.min(buffer.length,entry.size-offset), offset);
      if (!count) return false;
      hash.update(buffer.subarray(0,count));
      offset += count;
    }
    return fs.fstatSync(fd).size === entry.size && hash.digest('hex') === entry.sha256;
  } finally { fs.closeSync(fd); }
}
function verifyPortablePayload(root, manifest) {
  if (manifest?.version !== 1 || !Array.isArray(manifest.files) || !manifest.files.length ||
      manifest.files.length > fileLimit || !fs.lstatSync(root).isDirectory()) return false;
  const entries = new Map();
  let payloadBytes = 0;
  for (const entry of manifest.files) {
    if (!entry || typeof entry.path !== 'string' || entries.has(entry.path) ||
        !Number.isSafeInteger(entry.size) || entry.size < 0 || !hashPattern.test(entry.sha256)) return false;
    payloadBytes += entry.size;
    if (payloadBytes > packageLimit) return false;
    entries.set(entry.path, entry);
  }
  const buffer = Buffer.alloc(128 * 1024);
  const pending = [{directory:root, prefix:''}];
  let seen = 0;
  while (pending.length) {
    const {directory,prefix} = pending.pop();
    for (const item of fs.readdirSync(directory,{withFileTypes:true})) {
      if (++seen > fileLimit) return false;
      const path = join(directory,item.name);
      const key = prefix+item.name;
      const info = fs.lstatSync(path);
      if (info.isDirectory()) pending.push({directory:path,prefix:key+'/'});
      else {
        const entry = entries.get(key);
        if (!info.isFile() || !entry || info.size !== entry.size || !matches(path,entry,buffer)) return false;
        entries.delete(key);
      }
    }
  }
  return entries.size === 0;
}
module.exports = {verifyPortablePayload};
