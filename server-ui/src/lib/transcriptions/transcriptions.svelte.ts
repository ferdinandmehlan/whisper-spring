import { formatBytes, formatTimestampRange } from '#/lib/components/format';
import { options } from './options.svelte';

export interface TranscriptionSegment {
  start: number;
  end: number;
  text: string;
}

interface TranscriptionRequest {
  file: File;
  model: string;
  prompt?: string;
  stream: boolean;
  language?: string;
  translate?: boolean;
  temperature?: number;
  temperatureInc?: number;
  offsetTMs?: number;
  offsetN?: number;
  durationMs?: number;
  maxContext?: number;
  maxLen?: number;
  splitOnWord?: boolean;
  bestOf?: number;
  beamSize?: number;
  audioContext?: number;
  wordThreshold?: number;
  entropyThreshold?: number;
  logprobThreshold?: number;
}

export interface SubmittedRun {
  fileName: string;
  fileSize: string;
  model: string;
  prompt?: string;
}

export type RunPhase = 'idle' | 'waiting' | 'transcribing';

class TranscriptionState {
  file = $state<File | null>(null);
  prompt = $state('');
  isDragging = $state(false);
  isLoading = $state(false);
  waiting = $state(false);
  segments = $state<TranscriptionSegment[]>([]);
  error = $state<string | null>(null);
  submitted = $state<SubmittedRun | null>(null);

  get text(): string {
    return this.segments.map((segment) => segment.text.trim()).join(' ');
  }

  get phase(): RunPhase {
    if (this.waiting) return 'waiting';
    if (this.isLoading) return 'transcribing';
    return 'idle';
  }

  setFile(file: File) {
    this.file = file;
    this.error = null;
  }

  clearFile() {
    this.file = null;
  }

  reset() {
    this.file = null;
    this.prompt = '';
    this.segments = [];
    this.error = null;
    this.submitted = null;
    this.waiting = false;
  }

  async submit() {
    const file = this.file;
    if (!file || this.isLoading) return;

    const prompt = this.prompt.trim();
    const model = options.settings.model;
    if (!model) {
      this.error = 'Select a model first — every request must name one.';
      return;
    }

    this.isLoading = true;
    this.segments = [];
    this.error = null;
    this.submitted = { fileName: file.name, fileSize: formatBytes(file.size), model, prompt };
    this.isDragging = false;

    try {
      await streamTranscription(
        {
          ...$state.snapshot(options.settings),
          file,
          model,
          prompt: prompt || undefined,
          stream: true
        },
        {
          onWaiting: () => {
            this.waiting = true;
          },
          onStarted: () => {
            this.waiting = false;
          },
          onSegment: (segment) => {
            this.segments = [...this.segments, segment];
          }
        }
      );
      this.file = null;
    } catch (e) {
      this.error = e instanceof Error ? e.message : 'An error occurred';
    } finally {
      this.isLoading = false;
      this.waiting = false;
    }
  }

  exportText(): string {
    if (!options.settings.includeTimestamps) return this.text.trim();
    return this.segments
      .map(
        (segment) => `${formatTimestampRange(segment.start, segment.end)} ${segment.text.trim()}`
      )
      .join('\n');
  }

  async copy() {
    if (!this.text) return;
    await navigator.clipboard.writeText(this.exportText());
  }

  download() {
    const fileName = this.submitted?.fileName;
    if (!fileName) return;

    const blob = new Blob([this.exportText()], { type: 'text/plain' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${fileName.replace(/\.[^/.]+$/, '')}.txt`;
    link.click();
    URL.revokeObjectURL(url);
  }
}

export const transcription = new TranscriptionState();

/* ---------------------------------------------------------------------------
 * Transport: `POST /api/transcription`
 * ------------------------------------------------------------------------- */

function toFormData(request: TranscriptionRequest): FormData {
  const form = new FormData();
  for (const [key, value] of Object.entries(request) as [string, unknown][]) {
    if (value === undefined) continue;
    if (value instanceof File) {
      form.append(key, value);
      continue;
    }

    const field = String(value).trim();
    if (field) form.append(key, field);
  }
  return form;
}

interface StreamHandlers {
  onSegment: (segment: TranscriptionSegment) => void;
  onWaiting?: (model: string) => void;
  onStarted?: (model: string) => void;
}

/**
 * Post the file and hand the run's events to `handlers` as they arrive.
 *
 * The body is a sequence of SSE frames: `event:<name>` lines each followed by
 * one `data: {...}` line. A `waiting` frame says the model is in use, `started`
 * that the request holds the model, then one `segment` frame per transcribed
 * segment. Chunks arrive split at arbitrary points, so partial frames are
 * buffered until a complete line to parse falls out of the stream.
 */
async function streamTranscription(
  request: TranscriptionRequest,
  handlers: StreamHandlers
): Promise<void> {
  const response = await fetch('/api/transcription', {
    method: 'POST',
    body: toFormData(request)
  });
  if (!response.ok) {
    throw new Error((await response.text()) || `HTTP ${response.status}`);
  }
  if (!response.body) throw new Error('Response body is not readable');

  const emit = (event: string, line: string) => {
    const frame = line.startsWith('data:') ? line.slice(5).trim() : '';
    if (!frame || frame === '[DONE]') return;

    if (event === 'segment') {
      const segment = JSON.parse(frame) as TranscriptionSegment;
      handlers.onSegment(segment);
    } else if (event === 'waiting') {
      handlers.onWaiting?.((JSON.parse(frame) as { model: string }).model);
    } else if (event === 'started') {
      handlers.onStarted?.((JSON.parse(frame) as { model: string }).model);
    }
  };

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let pending = '';
  let event = '';

  const line = (chunk: string) => {
    if (chunk.startsWith('event:')) {
      event = chunk.slice(6).trim();
    } else if (chunk.startsWith('data:')) {
      emit(event, chunk);
    } else if (chunk === '') {
      event = '';
    }
  };

  while (true) {
    const { done, value } = await reader.read();
    if (value) pending += decoder.decode(value, { stream: true });
    const lines = pending.split('\n');
    pending = lines.pop() ?? '';
    for (const chunk of lines) line(chunk);
    if (done) break;
  }
  // A stream that ends without a trailing newline still owes its last line.
  line(pending);
}
