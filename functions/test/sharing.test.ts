import { beforeEach, describe, expect, it, vi } from 'vitest';
const fake = vi.hoisted(() => {
  const data = new Map<string, any>();
  let tail = Promise.resolve();
  const ref = (path: string): any => ({ path, id: path.split('/').at(-1), collection: (s: string) => ref(`${path}/${s}`),
    doc: (s = `event${data.size}`) => ref(`${path}/${s}`), where: (key: string, _op: string, value: unknown) => ({ path, filter: { key, value } }),
    limit: (limit: number) => ({ path, limit, get: async () => query({ path, limit }) }) });
  const snap = (path: string) => ({ ref: ref(path), id: path.split('/').at(-1), exists: data.has(path), data: () => structuredClone(data.get(path)),
    get: (key: string) => key.split('.').reduce((v, k) => v?.[k], data.get(path)) });
  const query = (r: any) => {
    const docs = [...data.keys()].filter(p => p.startsWith(r.path + '/') && p.split('/').length === r.path.split('/').length + 1)
      .filter(p => !r.filter || data.get(p)?.[r.filter.key] === r.filter.value).slice(0, r.limit ?? Infinity).map(snap);
    return { docs, size: docs.length };
  };
  const db = { collection: (s: string) => ref(s), runTransaction: (fn: any) => {
    const result = tail.then(async () => {
      const writes: (() => void)[] = [];
      const tx = { get: async (r: any) => {
        if (r.path.split('/').length % 2 === 0) return snap(r.path);
        return query(r);
      }, set: (r: any, value: any, options?: any) => writes.push(() => data.set(r.path, options?.merge ? { ...data.get(r.path), ...value } : structuredClone(value))),
      update: (r: any, value: any) => writes.push(() => {
        const document = structuredClone(data.get(r.path));
        for (const [field, next] of Object.entries(value)) {
          const path = field.split('.'), key = path.pop()!;
          const parent = path.reduce((object, part) => object[part], document);
          parent[key] = structuredClone(next);
        }
        data.set(r.path, document);
      }),
      create: (r: any, value: any) => writes.push(() => data.set(r.path, structuredClone(value))),
      delete: (r: any) => writes.push(() => data.delete(r.path)) };
      const value = await fn(tx); writes.forEach(write => write()); return value;
    });
    tail = result.then(() => undefined, () => undefined); return result;
  } };
  return { data, db };
});
vi.mock('firebase-admin/firestore', () => ({ getFirestore: () => fake.db }));
import { commitShared, removeShared } from '../src/sharing';
import { authorize, consume, profileInput, quotaWindows } from '../src/limits';
import { saveProfile, friendInvite, listFriends, updateDisplayName, setFriendNickname } from '../src/social';
import { resolveFriend } from '../src/friendMatching';
import { applyReminderAction } from '../../shared/src/reminderState';
import type { Proposal } from '../src/index';
import { checkedRule, type ScheduleDecision } from '../src/scheduleDecision';

function proposal(id = 'p'): Proposal {
  return { id, conversationId: 'c', action: 'create', targetId: null, baseVersion: null, originalWording: 'test',
    title: 'Meet', notes: '', rule: { kind: 'once', at: new Date(Date.now() + 3600000).toISOString() },
    repeatUntilDoneMinutes: null, snoozeMinutes: null, readback: '', preview: [], createdAt: Date.now(), expiresAt: Date.now() + 600000, participantIds: ['b'] };
}
function seed(p: Proposal) {
  fake.data.set('users/a', { profile: { displayName: 'Alice', username: 'alice' } });
  fake.data.set('users/b', { profile: { displayName: 'Bob', username: 'bob' } });
  fake.data.set('users/a/friends/b', { displayName: 'Bob' });
  fake.data.set(`users/a/proposals/${p.id}`, p);
  fake.data.set('users/a/conversations/c', { state: 'draft' });
}
beforeEach(() => fake.data.clear());

describe('editable profile names and private nicknames', () => {
  function request(uid: string, data: Record<string, unknown> = {}): any {
    return { auth: { uid, token: { firebase: { sign_in_provider: 'google.com' }, email_verified: true } }, data };
  }

  beforeEach(() => {
    const alice = { displayName: 'Alice', username: 'alice' };
    const bob = { displayName: 'Bob', username: 'bob' };
    fake.data.set('users/a', { profile: alice, inviteToken: 'current' });
    fake.data.set('users/b', { profile: bob });
    fake.data.set('usernames/alice', { uid: 'a' });
    fake.data.set('users/a/friends/b', { ...bob, nickname: 'Bobby' });
    fake.data.set('users/b/friends/a', { ...alice, nickname: 'Al' });
    fake.data.set('friendInvites/current', { uid: 'a', profile: alice, expiresAt: Date.now() + 60_000 });
  });

  it('updates reciprocal names and the current invite while preserving handles and nicknames', async () => {
    fake.data.set('users/a/friends/missing', { displayName: 'Missing', username: 'missing' });
    await expect(updateDisplayName.run(request('a', { displayName: '  Álison  ' }))).resolves.toEqual({ displayName: 'Álison' });
    const { friends } = await listFriends.run(request('b'));
    expect(friends).toEqual([{ uid: 'a', displayName: 'Álison', username: 'alice', nickname: 'Al' }]);
    expect(resolveFriend('Alison', friends as Parameters<typeof resolveFriend>[1]).selected?.uid).toBe('a');
    expect(fake.data.get('users/a/friends/b').nickname).toBe('Bobby');
    expect(fake.data.has('users/missing/friends/a')).toBe(false);
    expect(fake.data.get('usernames/alice')).toEqual({ uid: 'a' });
    expect(fake.data.get('friendInvites/current').profile).toEqual({ displayName: 'Álison', username: 'alice' });
  });

  it.each(['   ', 'A\nB', 'x'.repeat(61)])('rejects invalid display name %j', async displayName => {
    await expect(updateDisplayName.run(request('a', { displayName }))).rejects.toMatchObject({ code: 'invalid-argument' });
  });

  it('sets and clears a nickname only for the owner', async () => {
    await expect(setFriendNickname.run(request('a', { uid: 'b', nickname: '  Rob  ' }))).resolves.toEqual({ nickname: 'Rob' });
    expect(fake.data.get('users/a/friends/b')).toEqual({ displayName: 'Bob', username: 'bob', nickname: 'Rob' });
    expect(fake.data.get('users/b/friends/a').nickname).toBe('Al');
    expect(fake.data.get('users/b').profile).toEqual({ displayName: 'Bob', username: 'bob' });
    await expect(setFriendNickname.run(request('a', { uid: 'b', nickname: '  ' }))).resolves.toEqual({ nickname: null });
    expect(fake.data.get('users/a/friends/b').displayName).toBe('Bob');
    await expect(setFriendNickname.run(request('a', { uid: 'b', nickname: 'x'.repeat(61) }))).rejects.toMatchObject({ code: 'invalid-argument' });
    await expect(setFriendNickname.run(request('a', { uid: 'b', nickname: 'A\tB' }))).rejects.toMatchObject({ code: 'invalid-argument' });
    fake.data.delete('users/a/friends/b');
    await expect(setFriendNickname.run(request('a', { uid: 'b', nickname: 'Rob' }))).rejects.toMatchObject({ code: 'not-found' });
  });

  it('preserves both nicknames on acceptance and retry between existing friends', async () => {
    const accept = request('b', { token: 'current', accept: true });
    await friendInvite.run(accept);
    await friendInvite.run(accept);
    expect(fake.data.get('users/a/friends/b').nickname).toBe('Bobby');
    expect(fake.data.get('users/b/friends/a').nickname).toBe('Al');
  });

  it('uses exact nicknames and confirms collisions or fuzzy nickname matches', () => {
    const friends = [
      { uid: 'a', username: 'alice', displayName: 'Alice', nickname: 'Bobby' },
      { uid: 'b', username: 'bob', displayName: 'Bobby Ward', nickname: 'Robert' },
      { uid: 'c', username: 'charlie', displayName: 'Charlie', nickname: 'Robert' },
    ];
    expect(resolveFriend('Bobby', friends).matches.map(f => f.uid)).toEqual(['a', 'b']);
    expect(resolveFriend('Bobby', friends).selected).toBeUndefined();
    expect(resolveFriend('Robert', friends).matches).toHaveLength(2);
    expect(resolveFriend('Robert', friends).selected).toBeUndefined();
    expect(resolveFriend('@bob', friends).selected?.uid).toBe('b');
    expect(resolveFriend('Bobby', friends.slice(0, 1)).selected?.uid).toBe('a');
    expect(resolveFriend('Boby', friends.slice(0, 1))).toMatchObject({ matches: [friends[0]] });
    expect(resolveFriend('Boby', friends.slice(0, 1)).selected).toBeUndefined();
  });
});
describe('shared reminder transactions', () => {
  it('replaces a legacy rule in the canonical reminder and each view', async () => {
    const p = proposal();
    p.rule = { kind: 'monthly_range', startAt: '2026-01-01T00:00:00Z', timeZone: 'UTC',
      hour: 9, minute: 0, startDayOfMonth: 1, endDayOfMonth: 10 };
    seed(p);
    const { reminderId } = await commitShared('a', p, false);
    const decision: ScheduleDecision = { ...p.rule, kind: 'monthly_ranges', at: null, endAt: null,
      everyMinutes: null, daysOfWeek: [], dayOfMonth: null, weekOfMonth: null, month: null,
      startDayOfMonth: null, endDayOfMonth: null,
      ranges: [{ startDay: 1, endDay: 10, everyDays: 2 }, { startDay: 10, endDay: 22, everyDays: 1 }] };
    const rule = checkedRule(decision, { rule: p.rule });
    expect(rule).toEqual({ kind: 'monthly_ranges', startAt: p.rule.startAt, timeZone: 'UTC',
      hour: 9, minute: 0, ranges: decision.ranges });
    expect(checkedRule({ ...decision, kind: null, ranges: [] }, { rule })).toEqual(rule);
    const edit: Proposal = { ...p, id: 'edit', action: 'edit', sharedVersion: 1, targetId: reminderId, rule };
    seed(edit);
    await commitShared('a', edit, false);
    for (const collection of ['sharedReminders', 'users/a/reminders', 'users/b/reminders']) {
      expect(fake.data.get(`${collection}/${reminderId}`).rule).toEqual(rule);
    }
  });

  it('replays a committed proposal after expiry instead of creating another reminder', async () => {
    const p = proposal(); seed(p);
    const result = await commitShared('a', p, true);
    fake.data.get(`users/a/proposals/${p.id}`).expiresAt = Date.now() - 1;
    expect(await commitShared('a', p, true)).toEqual(result);
    expect([...fake.data.keys()].filter(key => key.startsWith('sharedReminders/'))).toHaveLength(1);
  });

  it('returns a structured expiry reason for an uncommitted proposal', async () => {
    const p = proposal(); p.expiresAt = Date.now() - 1; seed(p);
    await expect(commitShared('a', p, false)).rejects.toMatchObject({
      code: 'failed-precondition', details: { reason: 'proposal_expired' },
    });
  });

  it('creates a canonical record and independent personal delivery state; confirmation is idempotent', async () => {
    const p = proposal(); seed(p); const result = await commitShared('a', p, true);
    expect(await commitShared('a', p, true)).toEqual(result);
    const id = result.reminderId, a = fake.data.get(`users/a/reminders/${id}`), b = fake.data.get(`users/b/reminders/${id}`);
    expect(fake.data.get(`sharedReminders/${id}`).participantIds).toEqual(['a', 'b']);
    expect(a.priority).toBe(true);
    const done = applyReminderAction(a, 'done', a.nextDueAt, null, `${id}_${a.nextDueAt}`, true);
    Object.assign(a, done); expect(a.status).toBe('completed'); expect(b.status).toBe('active');
  });
  it('refuses recipients removed since proposal and makes no partial writes', async () => {
    const p = proposal(); seed(p); fake.data.delete('users/a/friends/b');
    await expect(commitShared('a', p, false)).rejects.toMatchObject({ code: 'permission-denied' });
    expect([...fake.data.keys()].some(k => k.startsWith('sharedReminders/'))).toBe(false);
  });
  it('checks shared version, preserves personal overrides and updates both views', async () => {
    const p = proposal(); seed(p); const { reminderId: id } = await commitShared('a', p, true);
    fake.data.get(`users/b/reminders/${id}`).priorityOverride = false;
    const edit = { ...proposal('edit'), action: 'edit' as const, targetId: id, sharedId: id, sharedVersion: 1, title: 'Changed' };
    fake.data.set('users/a/proposals/edit', edit); fake.data.set('users/a/conversations/c', { state: 'draft' });
    await commitShared('a', edit, true);
    expect(fake.data.get(`users/b/reminders/${id}`).title).toBe('Changed');
    expect(fake.data.get(`users/b/reminders/${id}`).priority).toBe(false);
    fake.data.set('users/a/proposals/stale', { ...edit, id: 'stale' }); fake.data.set('users/a/conversations/c', { state: 'draft' });
    await expect(commitShared('a', { ...edit, id: 'stale' }, false)).rejects.toMatchObject({ code: 'failed-precondition' });
  });
  it('lets participants leave, rejects outsiders, and deletes for everyone', async () => {
    const p = proposal(); seed(p); const { reminderId: id } = await commitShared('a', p, false);
    await expect(removeShared('outsider', id, false)).rejects.toMatchObject({ code: 'not-found' });
    await removeShared('b', id, true);
    expect(fake.data.has(`users/b/reminders/${id}`)).toBe(false);
    expect(fake.data.get(`sharedReminders/${id}`).participantIds).toEqual(['a']);
    await expect(removeShared('b', id, false)).rejects.toMatchObject({ code: 'not-found' });
    await removeShared('a', id, false); expect(fake.data.has(`users/a/reminders/${id}`)).toBe(false);
  });
  it('keeps personal completion and snooze on content-only edits', async () => {
    const p = proposal(); seed(p); const { reminderId: id } = await commitShared('a', p, false);
    const a = fake.data.get(`users/a/reminders/${id}`), b = fake.data.get(`users/b/reminders/${id}`);
    a.status = 'completed'; a.nextDueAt = null; a.lastAcknowledgedScheduledAt = 123;
    b.nextDueAt = 999; b.currentScheduledAt = 123;
    const edit = { ...p, id: 'edit', action: 'edit' as const, targetId: id, sharedId: id, sharedVersion: 1, title: 'New title' };
    fake.data.set('users/a/proposals/edit', edit); fake.data.set('users/a/conversations/c', { state: 'draft' });
    await commitShared('a', edit, true);
    expect(fake.data.get(`users/a/reminders/${id}`).status).toBe('completed');
    expect(fake.data.get(`users/b/reminders/${id}`).nextDueAt).toBe(999);
    expect(fake.data.get(`users/b/reminders/${id}`).priority).toBe(true);
  });
});
describe('backend limits and identity', () => {
  it('rejects anonymous, unverified, and non-Google callers before consuming quota', async () => {
    for (const auth of [undefined, { uid: 'a', token: { email_verified: false, firebase: { sign_in_provider: 'google.com' } } },
      { uid: 'a', token: { email_verified: true, firebase: { sign_in_provider: 'password' } } }]) {
      await expect(authorize({ auth } as any)).rejects.toMatchObject({ code: 'permission-denied' });
    }
    expect(fake.data.size).toBe(0);
  });
  it('reserves usernames atomically and permits retry of the same profile', async () => {
    const req = (uid: string) => ({ auth: { uid, token: { email_verified: true, firebase: { sign_in_provider: 'google.com' } } }, data: { displayName: 'Alice', username: 'ALICE' } }) as any;
    const result = await Promise.allSettled([saveProfile.run(req('a')), saveProfile.run(req('b'))]);
    expect(result.filter(r => r.status === 'fulfilled')).toHaveLength(1);
    const owner = fake.data.get('usernames/alice').uid;
    await expect(saveProfile.run(req(owner))).resolves.toMatchObject({ profile: { username: 'alice' } });
  });
  it('previews without adding friends, then accepts once and rejects replay by another user', async () => {
    seed(proposal());
    fake.data.set('friendInvites/token', { uid: 'a', profile: { displayName: 'Alice' }, expiresAt: Date.now() + 10000 });
    const req = (uid: string, accept: boolean) => ({ auth: { uid, token: { email_verified: true, firebase: { sign_in_provider: 'google.com' } } }, data: { token: 'token', accept } }) as any;
    await friendInvite.run(req('b', false)); expect(fake.data.has('users/b/friends/a')).toBe(false);
    await friendInvite.run(req('b', true)); expect(fake.data.has('users/b/friends/a')).toBe(true);
    await expect(friendInvite.run(req('b', true))).resolves.toMatchObject({ accepted: true });
    await expect(friendInvite.run(req('c', true))).rejects.toMatchObject({ code: 'failed-precondition' });
    fake.data.get('friendInvites/token').expiresAt = 0;
    await expect(friendInvite.run(req('b', false))).rejects.toMatchObject({ code: 'not-found' });
  });
  it('enforces the combined global AI cap across concurrent accounts', async () => {
    const results = await Promise.allSettled(Array.from({ length: 105 }, (_, i) => consume(`user${i}`, 'ai')));
    expect(results.filter(r => r.status === 'fulfilled')).toHaveLength(100);
    expect(results.filter(r => r.status === 'rejected')).toHaveLength(5);
  });
  it('enforces burst limits without spending daily quota on rejected calls', async () => {
    await Promise.all(Array.from({ length: 5 }, () => consume('a', 'ai')));
    await expect(consume('a', 'ai')).rejects.toMatchObject({ code: 'resource-exhausted' });
    const global = [...fake.data.entries()].find(([key]) => key.includes('ai_global_'))!;
    expect(global[1].count).toBe(5);
  });
  it('resets the daily bucket at UTC midnight', () => {
    expect(quotaWindows('a', 'ai', Date.parse('2026-11-21T23:59:59Z'))[0].resetAt).toBe(Date.parse('2026-11-22T00:00:00Z'));
  });
  it('normalizes usernames and rejects invalid input', () => {
    expect(profileInput(' Alice ', 'Alice_1')).toEqual({ displayName: 'Alice', username: 'alice_1' });
    expect(() => profileInput('Alice', '../alice')).toThrow();
    expect(() => profileInput('', 'alice')).toThrow();
  });
  it('returns ambiguous matches rather than silently choosing a friend', () => {
    const friends = [{ uid: 'a', displayName: 'Alex Green', username: 'alexg' }, { uid: 'b', displayName: 'Alex Blue', username: 'alexb' }];
    expect(resolveFriend('Alex', friends).matches).toHaveLength(2);
    expect(resolveFriend('@alexg', friends).selected?.uid).toBe('a');
    expect(resolveFriend('Alxe', friends).matches).toHaveLength(2);
    expect(resolveFriend('Alxe', friends).selected).toBeUndefined();
  });
  it('handles name parts and reordered names, and confirms uncertain matches', () => {
    const friends = [{ uid: 'a', displayName: 'Sofía Patel', username: 'sofiap' }];
    expect(resolveFriend('  PATÉL, Sofia ', friends).selected?.uid).toBe('a');
    expect(resolveFriend('Patel', friends).selected?.uid).toBe('a');
    expect(resolveFriend('SofiaPatel', friends).selected?.uid).toBe('a');
    for (const name of ['Soifa', 'Sofea', 'Sophia']) {
      expect(resolveFriend(name, friends).matches.map(f => f.uid)).toEqual(['a']);
      expect(resolveFriend(name, friends).selected).toBeUndefined();
    }
  });
});
