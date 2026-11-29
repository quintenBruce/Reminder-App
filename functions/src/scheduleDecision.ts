import { HttpsError } from 'firebase-functions/v2/https';
import { validateRule, type MonthlyRange, type ScheduleRule } from '../../shared/src/schedule';

export function textValue(value: unknown, max = 1000): string {
  if (typeof value !== 'string' || !value.trim() || value.length > max) {
    throw new HttpsError('invalid-argument', 'Text is empty or too long.');
  }
  return value.trim();
}

export interface ScheduleDecision {
  kind: ScheduleRule['kind'] | null; at: string | null; startAt: string | null;
  everyMinutes: number | null; timeZone: string | null; hour: number | null;
  minute: number | null; daysOfWeek: number[]; dayOfMonth: number | null;
  weekOfMonth: number | null; startDayOfMonth: number | null; endDayOfMonth: number | null;
  ranges: MonthlyRange[];
  month: number | null; endAt: string | null;
}

export function checkedRule(d: ScheduleDecision, current?: { rule: ScheduleRule }, pending?: { rule: ScheduleRule | null } | null): ScheduleRule {
  if (!d.kind) {
    if (current) return current.rule;
    if (pending?.rule) return pending.rule;
    throw new HttpsError('invalid-argument', 'A schedule is required.');
  }
  let rule: ScheduleRule;
  if (d.kind === 'once') {
    rule = { kind: 'once', at: textValue(d.at, 50) };
  } else if (d.kind === 'interval') {
    rule = { kind: 'interval', startAt: textValue(d.startAt, 50), everyMinutes: d.everyMinutes ?? 0,
      ...(d.endAt ? { endAt: d.endAt } : {}) };
  } else {
    const clock = { startAt: textValue(d.startAt, 50), timeZone: textValue(d.timeZone, 80),
      hour: d.hour ?? -1, minute: d.minute ?? -1, ...(d.endAt ? { endAt: d.endAt } : {}) };
    rule = d.kind === 'monthly_ranges' ? { kind: d.kind, ...clock, ranges: d.ranges } : { kind: d.kind, ...clock,
      ...(['weekly', 'monthly_weekday', 'monthly_weekly', 'monthly_range'].includes(d.kind) ? { daysOfWeek: d.daysOfWeek } : {}),
      ...(d.kind === 'monthly' || d.kind === 'yearly' ? { dayOfMonth: d.dayOfMonth ?? 0 } : {}),
      ...(d.kind === 'monthly_weekday' ? { weekOfMonth: d.weekOfMonth ?? 0 } : {}),
      ...(d.kind === 'monthly_weekly' || d.kind === 'monthly_range' ? { startDayOfMonth: d.startDayOfMonth ?? 0 } : {}),
      ...(d.kind === 'monthly_range' ? { endDayOfMonth: d.endDayOfMonth ?? 0 } : {}),
      ...(d.kind === 'yearly' ? { month: d.month ?? 0 } : {}) };
  }
  try { validateRule(rule); } catch (error) {
    throw new HttpsError('invalid-argument', error instanceof Error ? error.message : 'Invalid schedule.');
  }
  return rule;
}
