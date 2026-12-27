import assert from 'node:assert/strict';
import test from 'node:test';
import {parseWorkflowSchedule, describeWorkflowSchedule, formatReminderTime} from './workflow-schedule.js';

test('validates weekday selection, clock time, zone and scheduled amount', () => {
  const schedule = parseWorkflowSchedule({days:[5,6,0,1,5],time:'10:00',timeZone:'Asia/Kolkata'},20);
  assert.deepEqual(schedule.days,[0,1,5,6]);
  assert.match(describeWorkflowSchedule(schedule),/Sun, Mon, Fri, Sat · 10:00/);
  assert.equal(parseWorkflowSchedule(null,0),null);
  for (const patch of [{days:[]},{days:[7]},{days:['1']},{time:'24:00'},{time:'10:60'},{timeZone:'wrong'},{enabled:'yes'}]) {
    assert.throws(()=>parseWorkflowSchedule({...schedule,...patch},20));
  }
  assert.throws(()=>parseWorkflowSchedule(schedule,0));
});

test('reminder times follow each zone across daylight saving changes', () => {
  const events = [
    { scheduledAt: '2026-03-08T06:59:00Z', timeZone: 'America/New_York' },
    { scheduledAt: '2026-03-08T07:00:00Z', timeZone: 'Asia/Kolkata' },
    { scheduledAt: '2026-03-08T07:00:00Z', timeZone: 'America/New_York' },
    { scheduledAt: '2026-03-08T18:30:00Z', timeZone: 'Asia/Kolkata' },
    { scheduledAt: 'unavailable', timeZone: 'Asia/Kolkata' },
  ];
  const expected = events.map(({ scheduledAt, timeZone }) =>
    new Date(scheduledAt).toLocaleTimeString('en-IN', { timeZone, hour: '2-digit', minute: '2-digit' }));
  assert.deepEqual(events.map(({ scheduledAt, timeZone }) => formatReminderTime(scheduledAt, timeZone)), expected);
});
