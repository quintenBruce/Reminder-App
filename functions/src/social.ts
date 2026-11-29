import { randomUUID } from 'node:crypto';
import { getFirestore } from 'firebase-admin/firestore';
import { HttpsError, onCall } from 'firebase-functions/v2/https';
import { authorize, consume, displayNameInput, identifier, limits, profileInput } from './limits';

const options = { region: process.env.FUNCTIONS_REGION || 'us-south1', maxInstances: 2 };
const user = (uid: string) => getFirestore().collection('users').doc(uid);
export const accountProfile = onCall(options, async request => {
  const uid = await authorize(request);
  return { profile: (await user(uid).get()).get('profile') ?? null };
});
export const saveProfile = onCall(options, async request => {
  const uid = await authorize(request), profile = profileInput(request.data?.displayName, request.data?.username);
  await getFirestore().runTransaction(async tx => {
    const ref = getFirestore().collection('usernames').doc(profile.username);
    const [account, reserved] = await Promise.all([tx.get(user(uid)), tx.get(ref)]);
    if (account.get('profile')) {
      if (account.get('profile.username') === profile.username && account.get('profile.displayName') === profile.displayName) return;
      throw new HttpsError('failed-precondition', 'Profile is already set up.');
    }
    if (reserved.exists) throw new HttpsError('already-exists', 'That username is taken. Try another.');
    tx.create(ref, { uid });
    tx.set(user(uid), { profile }, { merge: true });
  });
  return { profile };
});
export const updateDisplayName = onCall(options, async request => {
  const uid = await authorize(request), displayName = displayNameInput(request.data?.displayName);
  const db = getFirestore(), accountRef = user(uid);
  await db.runTransaction(async tx => {
    const account = await tx.get(accountRef);
    if (!account.get('profile')) throw new HttpsError('failed-precondition', 'Complete your profile first.');
    if (account.get('profile.displayName') === displayName) return;
    const friends = await tx.get(accountRef.collection('friends').limit(limits.friends));
    const token = account.get('inviteToken');
    const inviteRef = typeof token === 'string' ? db.collection('friendInvites').doc(token) : null;
    const [reciprocals, invite] = await Promise.all([
      Promise.all(friends.docs.map(doc => tx.get(user(doc.id).collection('friends').doc(uid)))),
      inviteRef ? tx.get(inviteRef) : null,
    ]);
    tx.update(accountRef, { 'profile.displayName': displayName });
    for (const reciprocal of reciprocals) {
      if (reciprocal.exists) tx.update(reciprocal.ref, { displayName });
    }
    if (invite?.exists && invite.get('uid') === uid) tx.update(invite.ref, { 'profile.displayName': displayName });
  });
  return { displayName };
});

export const setFriendNickname = onCall(options, async request => {
  const uid = await authorize(request), friend = identifier(request.data?.uid);
  const input = request.data?.nickname;
  if (typeof input !== 'string' || input.trim().length > 60 || /\p{Cc}/u.test(input))
    throw new HttpsError('invalid-argument', 'Enter a nickname of up to 60 characters.');
  const nickname = input.trim() || null;
  const ref = user(uid).collection('friends').doc(friend);
  await getFirestore().runTransaction(async tx => {
    const entry = await tx.get(ref);
    if (!entry.exists) throw new HttpsError('not-found', 'This person is no longer in your friends list.');
    tx.update(ref, { nickname });
  });
  return { nickname };
});

export const listFriends = onCall(options, async request => {
  const uid = await authorize(request);
  const friends = await user(uid).collection('friends').limit(limits.friends).get();
  return { friends: friends.docs.map(doc => ({ uid: doc.id, ...doc.data() })) };
});
export const createFriendInvite = onCall(options, async request => {
  const uid = await authorize(request); await consume(uid, 'invite');
  const token = randomUUID();
  await getFirestore().runTransaction(async tx => {
    const account = await tx.get(user(uid));
    if (!account.get('profile')) throw new HttpsError('failed-precondition', 'Complete your profile first.');
    const old = account.get('inviteToken');
    if (typeof old === 'string') tx.delete(getFirestore().collection('friendInvites').doc(old));
    tx.create(getFirestore().collection('friendInvites').doc(token), { uid, profile: account.get('profile'), expiresAt: Date.now() + 7 * 86_400_000 });
    tx.set(user(uid), { inviteToken: token }, { merge: true });
  });
  const project = process.env.GCLOUD_PROJECT || process.env.GOOGLE_CLOUD_PROJECT;
  return { token, url: `https://${project}.web.app/invite/${token}` };
});
export const friendInvite = onCall(options, async request => {
  const uid = await authorize(request); await consume(uid, 'invite');
  const token = identifier(request.data?.token), accept = request.data?.accept === true;
  return getFirestore().runTransaction(async tx => {
    const ref = getFirestore().collection('friendInvites').doc(token), invite = await tx.get(ref);
    if (!invite.exists || invite.get('expiresAt') <= Date.now()) throw new HttpsError('not-found', 'This invitation expired or was revoked. Ask for a new link.');
    const sender = invite.get('uid') as string;
    if (sender === uid) throw new HttpsError('invalid-argument', 'Send this link to a friend.');
    if (invite.get('acceptedBy') === uid) return { profile: invite.get('profile'), accepted: true };
    if (invite.get('acceptedBy')) throw new HttpsError('failed-precondition', 'This invitation has already been used.');
    if (!accept) return { profile: invite.get('profile'), accepted: false };
    const [account, senderAccount, mine, theirs] = await Promise.all([tx.get(user(uid)), tx.get(user(sender)),
      tx.get(user(uid).collection('friends')), tx.get(user(sender).collection('friends'))]);
    if (!account.get('profile')) throw new HttpsError('failed-precondition', 'Complete your profile first.');
    const exists = mine.docs.some(doc => doc.id === sender);
    if (!exists && (mine.size >= limits.friends || theirs.size >= limits.friends)) throw new HttpsError('resource-exhausted', 'Friend limit reached.');
    tx.set(user(uid).collection('friends').doc(sender), senderAccount.get('profile'), { merge: true });
    tx.set(user(sender).collection('friends').doc(uid), account.get('profile'), { merge: true });
    tx.update(ref, { acceptedBy: uid });
    return { profile: invite.get('profile'), accepted: true };
  });
});
export const removeFriend = onCall(options, async request => {
  const uid = await authorize(request), friend = identifier(request.data?.uid);
  const batch = getFirestore().batch();
  batch.delete(user(uid).collection('friends').doc(friend)); batch.delete(user(friend).collection('friends').doc(uid));
  await batch.commit(); return { removed: true };
});
export const revokeFriendInvite = onCall(options, async request => {
  const uid = await authorize(request);
  await getFirestore().runTransaction(async tx => {
    const account = await tx.get(user(uid));
    const token = account.get('inviteToken');
    if (typeof token === 'string') tx.delete(getFirestore().collection('friendInvites').doc(token));
    tx.set(user(uid), { inviteToken: null }, { merge: true });
  });
  return { revoked: true };
});
