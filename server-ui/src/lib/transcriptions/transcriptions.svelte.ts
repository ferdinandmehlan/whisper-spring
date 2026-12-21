import { formatBytes, formatTimestampRange } from '#/lib/components/format';
import { history, type TranscriptionRun } from './history.svelte';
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

/**
 * The workbench draft: a picked file, a prompt and whatever stopped the last
 * submit before a run could start. Everything that happens past a successful
 * submit belongs to a run in the history store instead.
 */
class TranscriptionState {
  file = $state<File | null>(null);
  prompt = $state('');
  isDragging = $state(false);
  error = $state<string | null>(null);

  setFile(file: File) {
    this.file = file;
    this.error = null;
  }

  clearFile() {
    this.file = null;
  }

  /**
   * Starts a run and returns it; the caller decides where to point the URL.
   * The draft is consumed synchronously, so a double click cannot start two
   * runs from one file, and the transport runs detached from the page that
   * pressed the button — segments land on the run whether its page is
   * mounted or not.
   */
  submit(): TranscriptionRun | null {
    const file = this.file;
    if (!file) return null;

    const prompt = this.prompt.trim();
    const model = options.settings.model;
    if (!model) {
      this.error = 'Select a model first — every request must name one.';
      return null;
    }

    this.error = null;
    this.isDragging = false;
    this.file = null;

    const run = history.createRun({
      fileName: file.name,
      fileSize: formatBytes(file.size),
      model,
      prompt: prompt || undefined
    });

    void this.execute(run.id, {
      ...$state.snapshot(options.settings),
      file,
      model,
      prompt: prompt || undefined,
      stream: true
    });

    return run;
  }

  private async execute(id: string, request: TranscriptionRequest) {
    try {
      await streamTranscription(request, {
        onWaiting: () => history.setStatus(id, 'waiting'),
        onStarted: (_model, durationMs) => {
          history.setStatus(id, 'transcribing');
          history.setProgress(id, 0, durationMs);
        },
        onProgress: (progress) => history.setProgress(id, progress),
        onSegment: (segment) => history.appendSegment(id, segment)
      });
      history.setStatus(id, 'done');
    } catch (e) {
      history.setStatus(id, 'failed', e instanceof Error ? e.message : 'An error occurred');
    }
  }

  exportText(run: TranscriptionRun): string {
    if (!options.settings.includeTimestamps) return runText(run);
    return run.segments
      .map(
        (segment) => `${formatTimestampRange(segment.start, segment.end)} ${segment.text.trim()}`
      )
      .join('\n');
  }

  async copy(run: TranscriptionRun) {
    const text = this.exportText(run);
    if (text) await navigator.clipboard.writeText(text);
  }

  download(run: TranscriptionRun) {
    const text = this.exportText(run);
    if (!text) return;

    const blob = new Blob([text], { type: 'text/plain' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${run.fileName.replace(/\.[^/.]+$/, '')}.txt`;
    link.click();
    URL.revokeObjectURL(url);
  }
}

function runText(run: TranscriptionRun): string {
  return run.segments.map((segment) => segment.text.trim()).join(' ');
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
  onStarted?: (model: string, durationMs?: number) => void;
  onProgress?: (progress: number) => void;
}

/**
 * Post the file and hand the run's events to `handlers` as they arrive.
 *
 * The body is a sequence of SSE frames: `event:<name>` lines each followed by
 * one `data: {...}` line. A `waiting` frame says the model is in use, `started`
 * that the request holds the model and how much audio it will process,
 * `progress` frames reporting the percentage processed so far, and one
 * `segment` frame per transcribed segment. Chunks arrive split at arbitrary
 * points, so partial frames are buffered until a complete line to parse falls
 * out of the stream.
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
      const started = JSON.parse(frame) as { model: string; durationMs?: number };
      handlers.onStarted?.(started.model, started.durationMs);
    } else if (event === 'progress') {
      handlers.onProgress?.((JSON.parse(frame) as { progress: number }).progress);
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
