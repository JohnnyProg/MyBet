// "Users" are just UUIDs created in this browser: the backend trusts the X-User-Id header
// (simplified auth, see docs/ARCHITECTURE.md), so there is no login. The list and the current user
// live in localStorage so they survive a reload.
import { newIdempotencyKey } from './api';

const USERS_KEY = 'betstream.users';
const CURRENT_KEY = 'betstream.currentUser';

export function loadUsers(): string[] {
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(USERS_KEY) ?? '[]');
    return Array.isArray(parsed) ? parsed.filter((u): u is string => typeof u === 'string') : [];
  } catch {
    return [];
  }
}

export function loadCurrentUser(): string | undefined {
  const current = localStorage.getItem(CURRENT_KEY) ?? undefined;
  return current && loadUsers().includes(current) ? current : undefined;
}

export function saveCurrentUser(userId: string): void {
  localStorage.setItem(CURRENT_KEY, userId);
}

/** Creates a new user (a random UUID), adds it to the list and makes it current. */
export function createUser(): string {
  const userId = newIdempotencyKey(); // any random UUID will do
  localStorage.setItem(USERS_KEY, JSON.stringify([...loadUsers(), userId]));
  saveCurrentUser(userId);
  return userId;
}
