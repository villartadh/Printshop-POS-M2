import test from 'node:test';
import assert from 'node:assert/strict';
import {hostedPilot, HOSTED_PILOT_ORIGIN} from '../src/server/hostedPilot.ts';
const id='a1234567-1234-4123-8123-123456789abc',actorId='b1234567-1234-4123-8123-123456789abc',createdAt='2026-12-02T00:00:00.000Z';
const p={outer:'synthetic.outer',device:'a'.repeat(64),id};
test('fixed origin, distinct credentials, no redirect, exact reply and safe errors',async()=>{
 const mock=async(url,opts)=>{assert.equal(url,HOSTED_PILOT_ORIGIN+'/api/pilot/device-probe');assert.equal(opts.redirect,'error');assert.equal(opts.headers.Authorization,'Bearer '+p.device);assert.equal(opts.headers['OAI-Sites-Authorization'],'Bearer '+p.outer);assert.deepEqual(JSON.parse(opts.body),{id,value:17});return Response.json({id,actorId,value:17,createdAt,status:'applied'},{status:201});};
 assert.deepEqual(await hostedPilot({...p,value:17},mock),{status:'applied',id,value:17,actorId,createdAt});
 assert.equal((await hostedPilot(p,async(url,opts)=>{assert.equal(url,HOSTED_PILOT_ORIGIN+'/api/pilot/device-probe?id='+id);assert.equal(opts.method,'GET');return Response.json({id,actorId,value:17,createdAt});})).status,'read');
 assert.equal((await hostedPilot({...p,value:17},async()=>Response.json({id,actorId,value:18,createdAt,status:'applied'},{status:201}))).status,'unavailable');
 assert.equal((await hostedPilot(p,async()=>new Response('secret',{status:403}))).status,'unauthorized');
 assert.equal((await hostedPilot(p,async()=>new Response('secret',{status:409}))).status,'conflict');
 await assert.rejects(()=>hostedPilot({...p,url:'https://evil.invalid'},mock));
 await assert.rejects(()=>hostedPilot({...p,outer:'injected\nheader'},mock));
});
