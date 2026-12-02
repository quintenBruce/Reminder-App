import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { nextOccurrence, previewOccurrences, type ReminderRecord, type ScheduleRule } from '../src/schedule';
import { afterDelivery, applyReminderAction, canPersistDelivery, currentAlertId, reminderGroup, reminderSection } from '../src/reminderState';

const monthlyRangeCases: { name: string; rule: Extract<ScheduleRule, { kind: 'monthly_ranges' }>;
  after: string; count: number; expected: string[] }[] = JSON.parse(readFileSync(
    new URL('../../android/app/src/test/resources/monthly-ranges.json', import.meta.url), 'utf8'));
const ms = (value: string) => Date.parse(value);
const iso = (value: number | null) => value === null ? null : new Date(value).toISOString();

function reminder(partial: Partial<ReminderRecord> = {}): ReminderRecord {
  return {
    id: 'r1', title: 'Take vitamins', notes: '', originalWording: '',
    rule: { kind: 'once', at: '2026-10-11T14:00:00-05:00' },
    repeatUntilDoneMinutes: null, status: 'active',
    nextDueAt: ms('2026-10-11T14:00:00-05:00'), currentScheduledAt: null,
    version: 1, createdAt: 0, updatedAt: 0, ...partial,
  };
}

describe('period completion', () => {
  const rule: ScheduleRule = {
    kind: 'monthly_ranges', startAt: '2026-12-01T08:00:00-06:00',
    timeZone: 'America/Chicago', hour: 8, minute: 0,
    ranges: [{ startDay: 1, endDay: 10, everyDays: 2 }, { startDay: 10, endDay: 22, everyDays: 1 }],
  };
  const due = ms('2026-12-12T08:00:00-06:00');
  const nextDay = ms('2026-12-13T08:00:00-06:00');
  const nextMonth = ms('2027-01-01T08:00:00-06:00');

  it('keeps the next day on skip or individual completion and advances the month only on explicit completion', () => {
    const r = reminder({ rule, lastScheduledAt: due, lastSentAt: due, currentScheduledAt: due });
    for (const action of ['done', 'skip'] as const) {
      expect(applyReminderAction(r, action, due, null, `r1_${due}`)).toMatchObject({
        nextDueAt: nextDay, lastAcknowledgedScheduledAt: due,
      });
    }
    expect(applyReminderAction(r, 'done_month', due, null, `r1_${due}`)).toMatchObject({
      nextDueAt: nextMonth, lastAcknowledgedScheduledAt: due, currentScheduledAt: null,
    });
  });

  it('keeps nudging the last occurrence and never uses a December button to complete January', () => {
    const last = ms('2026-12-22T08:00:00-06:00');
    const delivered = ms('2026-12-22T23:50:00-06:00');
    const r = reminder({ rule, lastScheduledAt: last, lastSentAt: delivered, currentScheduledAt: last });
    expect(afterDelivery(r, last, delivered, true).update.nextDueAt).toBe(delivered + 30 * 60_000);
    expect(applyReminderAction(r, 'done_month', nextMonth - 1000, null, `r1_${last}`).nextDueAt).toBe(nextMonth);
    expect(() => applyReminderAction({ ...r, lastScheduledAt: nextMonth, currentScheduledAt: nextMonth },
      'done_month', nextMonth, null, `r1_${last}`)).toThrow('no longer current');
  });
});

describe('deterministic recurrence', () => {
  it.each(monthlyRangeCases)('$name', ({ rule, after, count, expected }) => {
    expect(previewOccurrences(rule, ms(after), count)).toEqual(expected.map(ms));
  });

  it.each([[], [null], [{}], [{ startDay: 1, endDay: 2 }], ...[
    [0, 10, 1], [1, 32, 1], [3, 2, 1], [1.5, 3, 1], [1, 2.5, 1],
    [1, 5, 0], [1, 5, -1], [1, 5, 1.5], [1, 5, Number.MAX_SAFE_INTEGER + 1],
  ].map(([startDay, endDay, everyDays]) => [{ startDay, endDay, everyDays }])].map(ranges => ({ ranges })))
    ('rejects invalid monthly ranges $ranges', ({ ranges }) => {
      expect(() => nextOccurrence({ ...monthlyRangeCases[0].rule, ranges } as ScheduleRule, 0)).toThrow();
    });

  it('advances Done and caps snooze at the first daily occurrence', () => {
    const due = ms('2026-01-09T09:00:00Z');
    const next = ms('2026-01-10T09:00:00Z');
    const r = reminder({ rule: monthlyRangeCases[0].rule, currentScheduledAt: due, lastScheduledAt: due, lastSentAt: due });
    expect(applyReminderAction(r, 'done', due, null, `r1_${due}`).nextDueAt).toBe(next);
    expect(applyReminderAction(r, 'snooze', due, 1600, `r1_${due}`).nextDueAt).toBe(next);
  });

  it('includes both monthly range endpoints and rolls into the next month', () => {
    const rule = { kind: 'monthly_range', startDayOfMonth: 10, endDayOfMonth: 22,
      startAt: '2026-10-01T00:00:00Z', timeZone: 'UTC', hour: 9, minute: 0 } as const;
    expect(previewOccurrences(rule, ms('2026-11-21T09:00:00Z'), 2).map(iso))
      .toEqual(['2026-11-22T09:00:00.000Z', '2026-12-10T09:00:00.000Z']);
    expect(previewOccurrences({ ...rule, daysOfWeek: [1, 2, 3, 4, 5] }, ms('2026-11-19T09:00:00Z'), 2).map(iso))
      .toEqual(['2026-11-20T09:00:00.000Z', '2026-12-10T09:00:00.000Z']);
    expect(() => nextOccurrence({ ...rule, endDayOfMonth: 9 }, 0)).toThrow('Invalid monthly day range');
  });
  it('accepts a locally delivered due occurrence but rejects one before it is due', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    const r = reminder({ nextDueAt: due, lastSentAt: undefined, lastScheduledAt: undefined });
    expect(() => applyReminderAction(r, 'done', due - 1, null, `r1_${due}`, true)).toThrow('no longer current');
    expect(applyReminderAction(r, 'done', due, null, `r1_${due}`, true)).toMatchObject({
      nextDueAt: null, status: 'completed', lastAcknowledgedScheduledAt: due,
    });
    expect(applyReminderAction(r, 'snooze', due, 10, `r1_${due}`, true).nextDueAt).toBe(due + 600_000);
    expect(() => applyReminderAction(r, 'done', due, null, `r1_${due + 1}`, true)).toThrow('no longer current');
  });
  it('schedules an elapsed interval from its anchor, including after a late dispatcher', () => {
    const rule = { kind: 'interval' as const, startAt: '2026-10-11T09:00:00-05:00', everyMinutes: 5 };
    expect(iso(nextOccurrence(rule, ms('2026-10-11T09:11:00-05:00')))).toBe('2026-10-11T14:15:00.000Z');
    expect(previewOccurrences(rule, ms('2026-10-11T08:59:00-05:00'), 3).map(iso)).toEqual([
      '2026-10-11T14:00:00.000Z', '2026-10-11T14:05:00.000Z', '2026-10-11T14:10:00.000Z',
    ]);
  });

  it('keeps a daily 9 AM reminder at local 9 AM across fall DST', () => {
    const rule = { kind: 'daily' as const, startAt: '2026-10-31T09:00:00-05:00',
      timeZone: 'America/Chicago', hour: 9, minute: 0 };
    expect(previewOccurrences(rule, ms('2026-10-31T08:00:00-05:00'), 3).map(iso)).toEqual([
      '2026-10-31T14:00:00.000Z', '2026-11-01T15:00:00.000Z', '2026-11-02T15:00:00.000Z',
    ]);
  });

  it('moves a skipped spring 2:30 AM to a valid local time and fires once on fall repeat', () => {
    const spring = { kind: 'daily' as const, startAt: '2026-03-07T02:30:00-06:00',
      timeZone: 'America/Chicago', hour: 2, minute: 30 };
    expect(iso(nextOccurrence(spring, ms('2026-03-08T00:00:00-06:00')))).toBe('2026-03-08T08:30:00.000Z');
    const fall = { ...spring, startAt: '2026-10-31T01:30:00-05:00', hour: 1, minute: 30 };
    expect(iso(nextOccurrence(fall, ms('2026-11-01T00:00:00-05:00')))).toBe('2026-11-01T06:30:00.000Z');
    expect(iso(nextOccurrence(fall, ms('2026-11-01T01:30:00-05:00')))).toBe('2026-11-02T07:30:00.000Z');
  });

  it('clamps monthly day 31 to shorter months and respects an end date', () => {
    const rule = { kind: 'monthly' as const, startAt: '2026-01-01T00:00:00-06:00',
      timeZone: 'America/Chicago', hour: 9, minute: 0, dayOfMonth: 31,
      endAt: '2026-03-31T23:59:00-05:00' };
    expect(previewOccurrences(rule, ms('2026-01-01T00:00:00-06:00')).map(iso)).toEqual([
      '2026-01-31T15:00:00.000Z', '2026-02-28T15:00:00.000Z', '2026-03-31T14:00:00.000Z',
    ]);
  });

  it('schedules the third Sunday of each month at the local time across DST', () => {
    const rule = { kind: 'monthly_weekday' as const, startAt: '2026-01-01T00:00:00-06:00',
      timeZone: 'America/Chicago', hour: 12, minute: 0, daysOfWeek: [7], weekOfMonth: 3 };
    expect(previewOccurrences(rule, ms('2026-01-01T00:00:00-06:00'), 4).map(iso)).toEqual([
      '2026-01-18T18:00:00.000Z', '2026-02-15T18:00:00.000Z',
      '2026-03-15T17:00:00.000Z', '2026-04-19T17:00:00.000Z',
    ]);
  });

  it('uses the last weekday and skips months without a fifth one', () => {
    const base = { kind: 'monthly_weekday' as const, startAt: '2026-02-01T00:00:00-06:00',
      timeZone: 'America/Chicago', hour: 9, minute: 0, daysOfWeek: [1] };
    expect(iso(nextOccurrence({ ...base, weekOfMonth: -1 }, ms('2026-02-01T00:00:00-06:00'))))
      .toBe('2026-02-23T15:00:00.000Z');
    expect(iso(nextOccurrence({ ...base, weekOfMonth: 5 }, ms('2026-02-01T00:00:00-06:00'))))
      .toBe('2026-03-30T14:00:00.000Z');
  });

  it('restarts a Friday-after-the-10th window each month', () => {
    const rule = { kind: 'monthly_weekly' as const, startAt: '2026-01-01T00:00:00-06:00',
      timeZone: 'America/Chicago', hour: 12, minute: 0, daysOfWeek: [5], startDayOfMonth: 10 };
    expect(previewOccurrences(rule, ms('2026-01-01T00:00:00-06:00'), 5).map(iso)).toEqual([
      '2026-01-16T18:00:00.000Z', '2026-01-23T18:00:00.000Z',
      '2026-01-30T18:00:00.000Z', '2026-02-13T18:00:00.000Z',
      '2026-02-20T18:00:00.000Z',
    ]);
    expect(iso(nextOccurrence(rule, ms('2026-03-06T12:00:00-06:00'))))
      .toBe('2026-03-13T17:00:00.000Z');
    expect(iso(nextOccurrence(rule, ms('2026-04-09T12:00:00-05:00'))))
      .toBe('2026-04-10T17:00:00.000Z');
  });

  it('rejects invalid monthly weekday patterns', () => {
    const base = { startAt: '2026-01-01T00:00:00-06:00', timeZone: 'America/Chicago', hour: 12, minute: 0 };
    expect(() => nextOccurrence({ ...base, kind: 'monthly_weekday', daysOfWeek: [7, 1], weekOfMonth: 3 }, 0)).toThrow();
    expect(() => nextOccurrence({ ...base, kind: 'monthly_weekday', daysOfWeek: [7], weekOfMonth: 0 }, 0)).toThrow();
    expect(() => nextOccurrence({ ...base, kind: 'monthly_weekly', daysOfWeek: [5], startDayOfMonth: 32 }, 0)).toThrow();
  });

  it('rejects intervals shorter than five minutes', () => {
    expect(() => nextOccurrence({ kind: 'interval', startAt: '2026-01-01T00:00:00Z', everyMinutes: 4 }, 0)).toThrow();
  });
});

describe('reminder actions and delivery', () => {
  it('Dismiss leaves repeat-until-done nudges scheduled; Done stops them', () => {
    const scheduled = ms('2026-10-11T14:00:00-05:00');
    const now = scheduled + 60_000;
    const r = reminder({ repeatUntilDoneMinutes: 5, currentScheduledAt: scheduled, nextDueAt: now + 5 * 60_000 });
    expect(applyReminderAction(r, 'dismiss', now, null).nextDueAt).toBeUndefined();
    expect(applyReminderAction(r, 'done', now, null)).toMatchObject({ nextDueAt: null, status: 'completed' });
  });

  it('Snooze delays this alert and keeps its original occurrence ID', () => {
    const scheduled = ms('2026-10-11T14:00:00-05:00');
    const r = reminder({ nextDueAt: null, lastScheduledAt: scheduled, lastSentAt: scheduled });
    const result = applyReminderAction(r, 'snooze', scheduled + 60_000, 10, `r1_${scheduled}`);
    expect(result.currentScheduledAt).toBe(scheduled);
    expect(result.nextDueAt).toBe(scheduled + 11 * 60_000);
  });

  it('uses an exact evening snooze time', () => {
    const due = ms('2026-11-07T15:00:00Z');
    const evening = ms('2026-11-08T00:00:00Z');
    const r = reminder({ rule: { kind: 'once', at: '2026-11-07T15:00:00Z' },
      lastScheduledAt: due, lastSentAt: due, currentScheduledAt: due });
    expect(applyReminderAction(r, 'snooze', due + 1000, 10, `r1_${due}`, false, evening).nextDueAt)
      .toBe(evening);
  });

  it('replaces an unanswered interval occurrence at the next regular time', () => {
    const due = ms('2026-10-11T09:00:00-05:00');
    const r = reminder({ rule: { kind: 'interval', startAt: '2026-10-11T09:00:00-05:00', everyMinutes: 5 },
      lastScheduledAt: due, lastSentAt: due + 1000, nextDueAt: due + 300_000 });
    const snoozed = reminder({ ...r, ...applyReminderAction(r, 'snooze', due + 2000, 10, `r1_${due}`) });
    expect(snoozed.nextDueAt).toBe(due + 300_000);
    expect(snoozed.currentScheduledAt).toBeNull();
    const sent = afterDelivery(snoozed, due + 300_000, due + 301_000, true);
    expect(sent.update.nextDueAt).toBe(due + 600_000);
  });

  it('Done on a delivered notification does not skip the next base occurrence', () => {
    const prior = ms('2026-10-11T09:00:00-05:00');
    const next = ms('2026-10-12T09:00:00-05:00');
    const r = reminder({ rule: { kind: 'daily', startAt: '2026-10-11T09:00:00-05:00',
      timeZone: 'America/Chicago', hour: 9, minute: 0 }, lastScheduledAt: prior,
      lastSentAt: prior, nextDueAt: next });
    const result = applyReminderAction(r, 'done', prior + 60_000, null, `r1_${prior}`);
    expect(result.nextDueAt).toBeUndefined();
    expect(result.status).toBeUndefined();
    expect(result.lastAcknowledgedScheduledAt).toBe(prior);
    expect(reminderGroup({ ...r, ...result }, prior + 60_000).alert).toBeNull();
  });

  it('Upcoming actions target a recent alert but not an old recurrence', () => {
    const prior = ms('2026-10-11T09:00:00-05:00');
    const next = ms('2026-10-12T09:00:00-05:00');
    const r = reminder({ lastScheduledAt: prior, lastSentAt: prior, nextDueAt: next });
    expect(currentAlertId(r, prior + 60_000)).toBe(`r1_${prior}`);
    expect(currentAlertId(r, prior + 25 * 60 * 60_000)).toBeUndefined();
    const done = applyReminderAction(r, 'done', prior + 60_000, null, currentAlertId(r, prior + 60_000));
    expect(done.nextDueAt).toBeUndefined();
  });

  it('backs off failed push attempts and keeps the original due instant', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    const result = afterDelivery(reminder({ failedAttempts: 2 }), due, due + 60_000, false);
    expect(result.update.nextDueAt).toBe(due + 5 * 60_000);
    expect(result.update.currentScheduledAt).toBe(due);
    expect(result.occurrenceStatus).toBe('retry');
  });

  it('keeps a sent final occurrence active until Done', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    const sent = afterDelivery(reminder(), due, due + 1000, true);
    expect(sent.update.nextDueAt).toBe(due + 1_000 + 30 * 60_000);
    const delivered = reminder(sent.update);
    expect(reminderSection(delivered)).toBe('upcoming');
    expect(reminderGroup(delivered, due + 2000).alert?.occurrenceId).toBe(`r1_${due}`);
    expect(applyReminderAction(delivered, 'done', due + 2000, null, `r1_${due}`)).toMatchObject({ status: 'completed' });
    expect(applyReminderAction(delivered, 'snooze', due + 2000, 10, `r1_${due}`)).toMatchObject({ nextDueAt: due + 602000 });
  });

  it('keeps an endless daily schedule and replaces a nudge with the next day', () => {
    const first = ms('2026-11-01T09:00:00-06:00');
    const rule = { kind: 'daily' as const, startAt: '2026-11-01T09:00:00-06:00',
      timeZone: 'America/Chicago', hour: 9, minute: 0 };
    expect(previewOccurrences(rule, first, 5)).toHaveLength(5);
    const r = reminder({ rule, nextDueAt: first });
    const sent = afterDelivery(r, first, first + 1000, true);
    expect(sent.update.nextDueAt).toBe(first + 1000 + 30 * 60_000);
    const tomorrow = nextOccurrence(rule, first)!;
    const late = afterDelivery(r, first, tomorrow - 10 * 60_000, true);
    expect(late.update.nextDueAt).toBe(tomorrow);
    expect(late.update.currentScheduledAt).toBeNull();
  });

  it('groups one-time, daily, finite, and repeat-until-Done schedules', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    expect(reminderGroup(reminder(), due - 1000).future).toEqual([due]);
    const daily = reminder({ rule: { kind: 'daily', startAt: '2026-10-11T14:00:00-05:00',
      timeZone: 'America/Chicago', hour: 14, minute: 0 } });
    expect(reminderGroup(daily, due - 1000).future).toHaveLength(3);
    const finite = reminder({ rule: { kind: 'interval', startAt: '2026-10-11T14:00:00-05:00',
      everyMinutes: 5, endAt: '2026-10-11T14:10:00-05:00' } });
    expect(reminderGroup(finite, due - 1000).future).toEqual([due, due + 300_000, due + 600_000]);
    const nudging = reminder({ repeatUntilDoneMinutes: 5, lastSentAt: due + 1000,
      lastScheduledAt: due, currentScheduledAt: due, nextDueAt: due + 301_000 });
    const group = reminderGroup(nudging, due + 2000);
    expect(group.alert?.nextNudgeAt).toBe(due + 301_000);
    expect(group.future).toEqual([]);
    expect(group.retryAt).toBeNull();
  });

  it('shows a failed delivery as a retry without an actionable alert', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    const failed = reminder({ currentScheduledAt: due, nextDueAt: due + 60_000 });
    expect(reminderGroup(failed, due + 1000)).toMatchObject({ alert: null, retryAt: due + 60_000 });
  });

  it('does not allow acting on an acknowledged alert again', () => {
    const due = ms('2026-10-11T14:00:00-05:00');
    const r = reminder({ lastSentAt: due, lastScheduledAt: due, lastAcknowledgedScheduledAt: due });
    expect(() => applyReminderAction(r, 'snooze', due + 1000, 10, `r1_${due}`)).toThrow('already done');
  });

  it('rejects an in-flight delivery after deletion stops scheduling', () => {
    const claimed = reminder({ version: 4, leaseUntil: 1234 });
    expect(canPersistDelivery(claimed, 4, 1234)).toBe(true);
    const stopped = reminder({ ...claimed, status: 'canceled', nextDueAt: null, leaseUntil: 0,
      deletionRequestedAt: 5678, version: 5 });
    expect(canPersistDelivery(stopped, 4, 1234)).toBe(false);
    expect(canPersistDelivery(null, 4, 1234)).toBe(false);
  });
});
