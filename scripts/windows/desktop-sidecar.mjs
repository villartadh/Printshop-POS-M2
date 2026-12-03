import {run} from './lifecycle.mjs';
const home=process.argv[2];
if(typeof process.send!=='function'||!home) throw Error('Desktop IPC required');
const controller=new AbortController();
process.on('message',message=>{if(message?.type==='stop') controller.abort();});
process.once('disconnect',()=>controller.abort());
try{
  await run(home,{signal:controller.signal,onReady:origin=>process.send?.({type:'ready',origin})});
} finally { if(process.connected) process.disconnect(); }
