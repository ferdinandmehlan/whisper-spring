/**
 * Display formatting for the app panes.
 *
 * Kept free of Svelte imports so both the stores and the components can use it,
 * and so it is trivially unit-testable. There is one formatter per *shape*, not
 * per caller: the live clock, the transcript gutter and the export all read the
 * same `mm:ss`, and a second copy of that arithmetic is a bug waiting to happen.
 */

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const BYTE_UNITS = ['kB', 'MB', 'GB', 'TB'];

/**
 * Bytes as a short human string: `77.7 MB`, `142 MB`, `3.1 GB`.
 *
 * One decimal below ten, none above: the models list is a table, and a column
 * of `77.7 MB / 142.0 MB / 3.1 GB` does not line up. A null size means the
 * server could not stat the file, which is a fact worth showing as `—` rather
 * than as a zero.
 */
export function formatBytes(bytes: number | null): string {
  if (bytes === null || !Number.isFinite(bytes)) return '—';
  if (bytes < 1024) return `${bytes} B`;

  let value = bytes / 1024;
  let unit = 0;
  while (value >= 1024 && unit < BYTE_UNITS.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value < 10 ? value.toFixed(1) : Math.round(value)} ${BYTE_UNITS[unit]}`;
}

/**
 * Milliseconds as `mm:ss`, for transcript gutters, elapsed clocks and status
 * strips. Minutes are not capped at 60: a 90-minute file reads `90:00`, which
 * is what a transcript gutter wants, not `01:30:00`.
 */
export function formatClock(ms: number): string {
  const totalSeconds = Math.floor(ms / 1000);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

/** Milliseconds as `HH:MM:SS.mmm`, for exported transcripts with timestamps. */
export function formatTimestamp(ms: number): string {
  const totalSeconds = ms / 1000;
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = Math.floor(totalSeconds % 60);
  const milliseconds = Math.floor(ms % 1000);
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}.${String(milliseconds).padStart(3, '0')}`;
}

export function formatTimestampRange(start: number, end: number): string {
  return `[${formatTimestamp(start)} - ${formatTimestamp(end)}]`;
}

/**
 * An ISO timestamp as `16 Dec 2026, 11:20`, for run headers. Handmade rather
 * than `toLocaleString`: the same input must read the same on every machine,
 * or a screenshot stops being evidence.
 */
export function formatDateTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';

  const hours = String(date.getHours()).padStart(2, '0');
  const minutes = String(date.getMinutes()).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  const month = MONTHS[date.getMonth()];
  return `${day} ${month} ${date.getFullYear()}, ${hours}:${minutes}`;
}

/**
 * An ISO timestamp at the width the rail can afford: `now`, then `5m`, `3h`,
 * `2d`, and `16 Dec` once a week has passed. Capped at days because a
 * 200px sidebar column is no place for a full date.
 */
export function formatRelative(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';

  const minutes = Math.floor((Date.now() - date.getTime()) / 60_000);
  if (minutes < 1) return 'now';
  if (minutes < 60) return `${minutes}m`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h`;
  const days = Math.floor(hours / 24);
  if (days < 7) return `${days}d`;
  return `${String(date.getDate()).padStart(2, '0')} ${MONTHS[date.getMonth()]}`;
}
