import test from 'node:test';
import assert from 'node:assert/strict';
import { DEFAULT_OFF_HOURS, offHoursWindow, parseOffHoursSettings, shouldRepeatOffHoursAlert } from '../src/shared/offHoursStock.ts';
const optIn={...DEFAULT_OFF_HOURS,enabled:true};
const at=(stamp)=>new Date(stamp);

test('off-hours alerts are opt-in and use Philippine weekday and weekend boundaries',()=>{
  assert.equal(offHoursWindow(DEFAULT_OFF_HOURS,at('2026-12-07T10:00:00Z')),null);
  assert.equal(offHoursWindow(optIn,at('2026-12-06T23:59:00Z')),'weekday');
  assert.equal(offHoursWindow(optIn,at('2026-12-07T00:00:00Z')),null);
  assert.equal(offHoursWindow(optIn,at('2026-12-07T09:59:59Z')),null);
  assert.equal(offHoursWindow(optIn,at('2026-12-07T10:00:00Z')),'weekday');
  assert.equal(offHoursWindow(optIn,at('2026-12-11T16:00:00Z')),'weekend');
  assert.equal(offHoursWindow({...optIn,weekends:false},at('2026-12-11T16:00:00Z')),null);
  assert.equal(offHoursWindow({...optIn,weekdays:false},at('2026-12-07T10:00:00Z')),null);
});
test('overnight business hours stay open across Manila midnight and invalid settings cannot enable the monitor',()=>{
  const night={...optIn,opens:'22:00',closes:'06:00'};
  assert.equal(offHoursWindow(night,at('2026-12-07T15:00:00Z')),null);
  assert.equal(offHoursWindow(night,at('2026-12-07T21:59:00Z')),null);
  assert.equal(offHoursWindow(night,at('2026-12-07T22:00:00Z')),'weekday');
  assert.deepEqual(parseOffHoursSettings(night),night);
  for (const v of [{opens:'24:00'},{opens:'6:00'},{closes:'08:00'},{weekdays:false,weekends:false},
    {enabled:'true'},{revision:'bad'}]) assert.equal(parseOffHoursSettings({...optIn,...v}),undefined);
});

test('alert mode and cooldown are validated and older settings preserve no-repeat behavior',()=>{
  const {triggerMode,cooldownMinutes,...older}=optIn;
  assert.deepEqual(parseOffHoursSettings(older),optIn);
  for (const cooldownMinutes of [0,4,1441,5.5,'60',true]) {
    assert.equal(parseOffHoursSettings({...optIn,cooldownMinutes}),undefined);
  }
  assert.equal(parseOffHoursSettings({...optIn,triggerMode:'invalid'}),undefined);
  assert.equal(parseOffHoursSettings({...optIn,triggerMode:'at_or_below_minimum',cooldownMinutes:1440}).cooldownMinutes,1440);
});
test('unresolved alerts repeat on the exact cooldown boundary and worsen immediately',()=>{
  const last={available:3,recordedAt:'2026-12-07T10:00:00.000Z'};
  assert.equal(shouldRepeatOffHoursAlert(last,3,5,at('2026-12-07T10:04:59.999Z')),false);
  assert.equal(shouldRepeatOffHoursAlert(last,3,5,at('2026-12-07T10:05:00.000Z')),true);
  assert.equal(shouldRepeatOffHoursAlert(last,3,null,at('2026-12-08T10:00:00.000Z')),false);
  assert.equal(shouldRepeatOffHoursAlert(last,2,60,at(last.recordedAt)),true);
  assert.equal(shouldRepeatOffHoursAlert(last,3,5,at('2026-12-07T09:59:00.000Z')),false);
});
