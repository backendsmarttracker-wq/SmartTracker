/** Short-lived, memory-only read reuse. Keys include actor, permissions, scope and the full query. */
type Entry<T> = { value: T; until: number; keep: number; bytes: number };
type Pending = { controller: AbortController; readers: number; promise: Promise<unknown>; resolve: (value: unknown) => void; reject: (error: unknown) => void; generation: number; timer: ReturnType<typeof setTimeout>; timedOut?: boolean };
const aborted = () => new DOMException("Read cancelled", "AbortError");
const slow = () => Error("The server is taking too long to answer. Retry in a moment.");
/**
 * `ttlMs` is how long a value is served without asking the server again. `staleMs` keeps it a while longer
 * for `peek`, so screens can paint the last known data while they revalidate (stale-while-revalidate).
 */
export function createScopedReadCache({ ttlMs = 5000, staleMs = 0, capacity = 64, byteLimit = 4_000_000, concurrency = 4, clock = Date.now } = {}) {
  const values = new Map<string, Entry<unknown>>(), pending = new Map<string, Pending>();
  const queue: { key: string; entry: Pending; load: (signal: AbortSignal) => Promise<unknown> }[] = [];
  let active = 0, bytes = 0, generation = 0;
  function discard(key: string) { const item = values.get(key); if (item) { bytes -= item.bytes; values.delete(key); } }
  function pump() {
    while (active < concurrency && queue.length) {
      const job = queue.shift()!;
      if (job.entry.controller.signal.aborted) { job.entry.reject(aborted()); clearTimeout(job.entry.timer); if (pending.get(job.key) === job.entry) pending.delete(job.key); continue; }
      active++;
      Promise.resolve().then(() => job.load(job.entry.controller.signal)).then((value) => {
        if (job.entry.controller.signal.aborted || job.entry.generation !== generation) throw aborted();
        const size = new TextEncoder().encode(JSON.stringify(value)).byteLength;
        if (size <= Math.min(512_000, byteLimit)) {
          discard(job.key); values.set(job.key, { value, until: clock() + ttlMs, keep: clock() + ttlMs + staleMs, bytes: size }); bytes += size;
          while (values.size > capacity || bytes > byteLimit) discard(values.keys().next().value!);
        }
        job.entry.resolve(value);
      }).catch((error) => { if (pending.get(job.key) === job.entry) pending.delete(job.key); job.entry.reject(job.entry.timedOut ? slow() : job.entry.controller.signal.aborted ? aborted() : error); }).finally(() => { clearTimeout(job.entry.timer); if (pending.get(job.key) === job.entry) pending.delete(job.key); active--; pump(); });
    }
  }
  function subscribe<T>(entry: Pending, signal?: AbortSignal): Promise<T> {
    entry.readers++;
    return new Promise<T>((resolve, reject) => {
      let done = false;
      function finish() { if (done) return false; done = true; entry.readers--; signal?.removeEventListener("abort", cancel); return true; }
      function cancel() { if (finish()) { if (!entry.readers) entry.controller.abort(); reject(aborted()); } }
      signal?.addEventListener("abort", cancel, { once: true });
      entry.promise.then((value) => { if (finish()) resolve(value as T); }, (error) => { if (finish()) reject(error); });
      if (signal?.aborted) cancel();
    });
  }
  return {
    get<T>(key: string, load: (signal: AbortSignal) => Promise<T>, signal?: AbortSignal): Promise<T> {
      if (signal?.aborted) return Promise.reject(aborted());
      const hit = values.get(key);
      if (hit && hit.until > clock()) { values.delete(key); values.set(key, hit); return Promise.resolve(hit.value as T); }
      if (hit && hit.keep <= clock()) discard(key);
      let entry = pending.get(key);
      if (entry?.controller.signal.aborted) { pending.delete(key); entry = undefined; }
      if (!entry) {
        if (pending.size >= 64) return Promise.reject(Error("Data requests are busy. Retry shortly."));
        const controller = new AbortController();
        let resolve!: (value: unknown) => void, reject!: (error: unknown) => void;
        const promise = new Promise<unknown>((yes, no) => { resolve = yes; reject = no; });
        entry = { controller, readers: 0, promise, resolve, reject, generation, timer: setTimeout(() => { entry!.timedOut = true; controller.abort(); }, 15000) };
        pending.set(key, entry); queue.push({ key, entry, load });
      }
      const answer = subscribe<T>(entry, signal); pump(); return answer;
    },
    /** The cached value (possibly stale) without loading; `fresh` is false once the TTL has passed. */
    peek<T>(key: string): { value: T; fresh: boolean } | undefined {
      const hit = values.get(key), now = clock();
      if (!hit) return undefined;
      if (hit.keep <= now) { discard(key); return undefined; }
      return { value: hit.value as T, fresh: hit.until > now };
    },
    clear() {
      generation++; values.clear(); bytes = 0;
      for (const entry of pending.values()) { clearTimeout(entry.timer); entry.controller.abort(); }
      for (const job of queue.splice(0)) job.entry.reject(aborted());
      pending.clear();
    },
    stats: () => ({ entries: values.size, bytes, active, queued: queue.length }),
  };
}
export function scopedReadKey(account: { id: string; roles: string[]; moduleAccess?: Record<string, string> }, scope: string[] | null, query: string) {
  return JSON.stringify([account.id, [...account.roles].sort(), Object.entries(account.moduleAccess ?? {}).sort(([left], [right]) => left.localeCompare(right)), scope === null ? null : [...scope].sort(), query]);
}
export const scopedReads = createScopedReadCache();
/** Register/table pages: 30 s fresh, then shown stale for up to 5 min while a background read refreshes them. */
export const tableReads = createScopedReadCache({ ttlMs: 30_000, staleMs: 300_000, capacity: 96 });
export const clearScopedReads = () => { scopedReads.clear(); tableReads.clear(); };
