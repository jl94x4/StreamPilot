/**
 * A small on-device log for troubleshooting (Settings > Logs). Kept short and plain: what each Home load
 * received, server requests that failed, and script errors. Nothing here leaves the device, and no tokens
 * or addresses are written to it.
 */
export type AppLogEntry = { at: number; kind: string; text: string; count: number };

const STORAGE_KEY = 'smp-app-logs-v1';
const MAX_ENTRIES = 120;

let entries: AppLogEntry[] = [];
const listeners = new Set<() => void>();
let saveTimer = 0;

const load = () => {
    try {
        const raw = window.localStorage?.getItem(STORAGE_KEY);
        const parsed = raw ? JSON.parse(raw) : [];
        if (Array.isArray(parsed)) {
            entries = parsed
                .filter((row) => row && typeof row.text === 'string' && typeof row.at === 'number')
                .slice(-MAX_ENTRIES)
                .map((row) => ({ at: row.at, kind: String(row.kind || 'app'), text: row.text, count: Number(row.count) || 1 }));
        }
    } catch {
        entries = [];
    }
};

const save = () => {
    if (saveTimer || typeof window === 'undefined') return;
    saveTimer = window.setTimeout(() => {
        saveTimer = 0;
        try {
            window.localStorage?.setItem(STORAGE_KEY, JSON.stringify(entries));
        } catch {
            /* storage full or blocked */
        }
    }, 1500);
};

const notify = () => listeners.forEach((fn) => { try { fn(); } catch { /* listener failed */ } });

/** Adds a line. The same line twice in a row is counted instead of repeated. */
export const logEvent = (kind: string, text: string) => {
    // Server error pages come back as HTML: keep just their words.
    const line = String(text || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 240);
    if (!line) return;
    const last = entries[entries.length - 1];
    if (last && last.kind === kind && last.text === line) {
        last.count += 1;
        last.at = Date.now();
    } else {
        entries.push({ at: Date.now(), kind, text: line, count: 1 });
        if (entries.length > MAX_ENTRIES) entries = entries.slice(-MAX_ENTRIES);
    }
    save();
    notify();
};

export const getLogs = (): AppLogEntry[] => entries;

export const clearLogs = () => {
    entries = [];
    try { window.localStorage?.removeItem(STORAGE_KEY); } catch { /* ignore */ }
    notify();
};

export const subscribeLogs = (fn: () => void) => {
    listeners.add(fn);
    return () => { listeners.delete(fn); };
};

export const formatLogTime = (at: number) => {
    const d = new Date(at);
    const two = (n: number) => String(n).padStart(2, '0');
    return `${two(d.getHours())}:${two(d.getMinutes())}:${two(d.getSeconds())}`;
};

export const formatLogLine = (row: AppLogEntry) => `${formatLogTime(row.at)} ${row.text}${row.count > 1 ? ` (x${row.count})` : ''}`;

if (typeof window !== 'undefined') {
    load();
    window.addEventListener('error', (event) => {
        logEvent('error', `Script error: ${event.message || 'unknown'}${event.filename ? ` (${String(event.filename).split('/').pop()}:${event.lineno || 0})` : ''}`);
    });
    window.addEventListener('unhandledrejection', (event) => {
        const reason = (event as PromiseRejectionEvent).reason;
        logEvent('error', `Unhandled: ${reason instanceof Error ? reason.message : String(reason ?? 'unknown')}`);
    });
    logEvent('app', 'App started');
}
