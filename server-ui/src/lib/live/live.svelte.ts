export const WAVE_BARS = 68;
export const SAMPLE_RATE = 16000;
export const BLOCK_SIZE = 4096;

/** Client-to-server envelope that asks the engine to commit the still-open utterance. */
const STOP_MESSAGE = '{"type":"stop"}';

import { DEFAULT_LIVE_SETTINGS, liveOptions } from '#/lib/live/liveOptions.svelte';
import { history } from '#/lib/transcriptions/history.svelte';
import { options } from '#/lib/transcriptions/options.svelte';
import type { TranscriptionSegment } from '#/lib/transcriptions/transcriptions.svelte';

/** One transcript line. t0/t1 are absolute ms from session start; the sliding engine sends none. */
interface LiveLine {
  text: string;
  t0: number | null;
  t1: number | null;
}

function toTranscriptionSegment(line: LiveLine): TranscriptionSegment {
  const start = line.t0 ?? 0;
  return { start, end: line.t1 ?? start, text: line.text };
}

/** Protocol v2: every frame is a JSON envelope with a type field. */
interface LiveControlMessage {
  type: 'waiting' | 'started' | 'partial' | 'committed' | 'error';
  engine?: string;
  text?: string;
  t0?: number;
  t1?: number;
  message?: string;
}

function parseControl(raw: string): LiveControlMessage | null {
  try {
    const parsed = JSON.parse(raw) as Partial<LiveControlMessage>;
    if (parsed && typeof parsed.type === 'string') {
      return parsed as LiveControlMessage;
    }
  } catch {
    // The protocol is JSON only; ignore anything that is not a parseable envelope.
  }
  return null;
}

class LiveState {
  isRecording = $state(false);
  isConnecting = $state(false);
  waiting = $state(false);
  /** Final lines, in order of arrival. */
  committed = $state<LiveLine[]>([]);
  /** The open utterance so far, replaced by each partial; at most one. */
  partial = $state<LiveLine | null>(null);
  /** Which engine the server reports for the session: "vad" or "sliding". */
  engine = $state<string | null>(null);
  level = $state(0);
  levels = $state<number[]>([]);
  error = $state<string | null>(null);
  elapsedMs = $state(0);

  /** The id of the run this session writes to, so pages can link to it. */
  runId = $state<string | null>(null);

  get segments(): number {
    return this.committed.length;
  }

  get transcript(): string {
    const lines = this.partial ? [...this.committed, this.partial] : this.committed;
    return lines.map((line) => line.text).join(' ');
  }

  get phase(): 'connecting' | 'waiting' | 'recording' | 'idle' {
    if (this.isConnecting) return 'connecting';
    if (this.isRecording) return this.waiting ? 'waiting' : 'recording';
    return 'idle';
  }

  #ws: WebSocket | null = null;
  #runId: string | null = null;
  #audioCtx: AudioContext | null = null;
  #stream: MediaStream | null = null;
  #source: MediaStreamAudioSourceNode | null = null;
  #processor: ScriptProcessorNode | null = null;
  #gain: GainNode | null = null;
  #startedAt = 0;
  #ticker: ReturnType<typeof setInterval> | null = null;
  #closeTimer: ReturnType<typeof setTimeout> | null = null;

  async toggle(runId?: string) {
    if (this.isRecording || this.isConnecting) {
      this.stop();
    } else {
      await this.start(runId);
    }
  }

  /** Start a new session, or restart an existing live run under the same id. */
  async start(runId?: string): Promise<string | null> {
    this.error = null;

    const model = options.settings.model;
    if (!model) {
      this.error = 'Select a model first — every live session must name one.';
      return null;
    }

    const existingRun = runId ? history.get(runId) : null;
    if (runId && (!existingRun || existingRun.source !== 'live')) {
      this.error = "This live session is not in this browser's history.";
      return null;
    }

    this.#runId = null;
    this.runId = null;
    this.committed = [];
    this.partial = null;
    this.engine = null;
    this.levels = [];
    this.elapsedMs = 0;
    this.level = 0;
    this.waiting = false;

    try {
      this.#stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      this.#audioCtx = new AudioContext({ sampleRate: SAMPLE_RATE });

      this.isConnecting = true;
      this.#ws = new WebSocket(liveUrl(model));

      const run =
        existingRun ??
        history.createRun({
          fileName: 'live-session',
          displayName: 'Live session',
          fileSize: '',
          model,
          source: 'live'
        });
      this.#runId = run.id;
      this.runId = run.id;
      // Reopened runs may already be done; make sure new segments can be appended.
      history.setStatus(run.id, 'transcribing');

      this.#ws.onopen = () => {
        this.isConnecting = false;
        this.isRecording = true;
        this.#startedAt = Date.now();
        this.#ticker = setInterval(() => {
          this.elapsedMs = Date.now() - this.#startedAt;
        }, 100);

        const ctx = this.#audioCtx;
        const stream = this.#stream;
        if (!ctx || !stream) return;

        this.#source = ctx.createMediaStreamSource(stream);
        this.#processor = ctx.createScriptProcessor(BLOCK_SIZE, 1, 1);

        this.#processor.onaudioprocess = (event: AudioProcessingEvent) => {
          if (this.#ws?.readyState !== WebSocket.OPEN) return;

          const input = event.inputBuffer.getChannelData(0);
          const pcm = new Int16Array(input.length);
          let peak = 0;
          for (let i = 0; i < input.length; i++) {
            const sample = Math.max(-1, Math.min(1, input[i]));
            peak = Math.max(peak, Math.abs(sample));
            pcm[i] = sample < 0 ? sample * 0x8000 : sample * 0x7fff;
          }
          // Smooth the meter: a raw peak per 256 ms block flickers.
          this.level = Math.max(peak, this.level * 0.7);
          this.#pushLevel(this.level);
          this.#ws.send(pcm.buffer);
        };

        this.#gain = ctx.createGain();
        this.#gain.gain.value = 0;

        this.#source.connect(this.#processor);
        this.#processor.connect(this.#gain);
        this.#gain.connect(ctx.destination);
      };

      this.#ws.onmessage = (event: MessageEvent) => {
        const control = parseControl(String(event.data));
        if (control === null) return;

        switch (control.type) {
          case 'waiting':
            this.waiting = true;
            if (this.#runId) history.setStatus(this.#runId, 'waiting');
            break;
          case 'started':
            this.waiting = false;
            this.engine = control.engine ?? null;
            if (this.#runId) history.setStatus(this.#runId, 'transcribing');
            break;
          case 'partial':
            if (typeof control.text === 'string' && control.text) {
              // A transcript frame proves the model is no longer queued behind a holder.
              this.waiting = false;
              this.partial = { text: control.text, t0: control.t0 ?? null, t1: null };
              if (this.#runId) history.setStatus(this.#runId, 'transcribing');
            }
            break;
          case 'committed':
            if (typeof control.text === 'string' && control.text) {
              this.waiting = false;
              this.partial = null;
              const line = {
                text: control.text,
                t0: control.t0 ?? null,
                t1: control.t1 ?? null
              };
              this.committed = [...this.committed, line];
              if (this.#runId) {
                history.appendSegment(this.#runId, toTranscriptionSegment(line));
              }
            }
            break;
          case 'error':
            this.error = control.message ?? 'Transcription failed on the server';
            this.stop();
            break;
        }
      };

      this.#ws.onerror = () => {
        if (this.isConnecting) {
          this.error = 'Could not connect to transcription server';
        } else {
          this.error = 'WebSocket connection error';
        }
        this.stop();
      };

      this.#ws.onclose = () => {
        if (this.isRecording || this.isConnecting) {
          this.error = 'Connection closed';
        }
        this.#finish();
      };
    } catch (e) {
      this.isConnecting = false;
      if (e instanceof Error) {
        if (e.name === 'NotAllowedError' || e.name === 'PermissionDeniedError') {
          this.error = 'Microphone access denied. Please allow microphone permissions.';
        } else if (e.name === 'NotSupportedError') {
          this.error = 'Audio format not supported by your browser.';
        } else {
          this.error = e.message;
        }
      } else {
        this.error = 'An unexpected error occurred';
      }
      if (existingRun) {
        // Restarting an existing run must not delete its previous transcript.
        history.setStatus(
          existingRun.id,
          'failed',
          this.error ?? 'The live session failed to start.'
        );
      }
      if (this.#runId) {
        if (!existingRun) history.remove(this.#runId);
        this.#runId = null;
        this.runId = null;
      }
      this.#stopAudio();
      this.cleanup();
      return null;
    }

    return this.#runId;
  }

  stop() {
    this.isConnecting = false;
    this.isRecording = false;
    this.waiting = false;
    this.#stopAudio();

    const socket = this.#ws;
    if (socket && socket.readyState === WebSocket.OPEN) {
      // Ask the server to commit the still-open utterance; it closes the connection once the
      // final sweep has delivered its last line, and onclose finishes the shutdown.
      socket.send(STOP_MESSAGE);
      this.#closeTimer = setTimeout(() => {
        if (this.#ws === socket) this.cleanup();
      }, 8000);
      return;
    }
    this.#finish();
  }

  clear() {
    this.committed = [];
    this.partial = null;
    this.elapsedMs = 0;
    this.error = null;
  }

  /**
   * The server commits the still-open utterance in a final sweep and delivers it as a committed
   * line before closing; whatever is still open here (an empty sweep, or a connection that
   * dropped mid-sweep) is promoted from the last partial, the most recent decode of the same
   * utterance.
   */
  #promotePartial() {
    if (this.partial && this.partial.text) {
      this.committed = [
        ...this.committed,
        { text: this.partial.text, t0: this.partial.t0, t1: null }
      ];
    }
    this.partial = null;
  }

  #pushLevel(value: number) {
    const next = this.levels.length >= WAVE_BARS ? this.levels.slice(1) : this.levels.slice();
    next.push(value);
    this.levels = next;
  }

  /**
   * Finalizes the shutdown: the server's final sweep has been given its chance, so the
   * leftover partial becomes the last line and every resource is released.
   */
  #finish() {
    if (this.#closeTimer) {
      clearTimeout(this.#closeTimer);
      this.#closeTimer = null;
    }

    const finalPartial = this.partial;
    this.#promotePartial();

    const runId = this.#runId;
    if (runId) {
      if (finalPartial) {
        history.appendSegment(runId, toTranscriptionSegment(finalPartial));
      }
      const run = history.get(runId);
      if (run) {
        // Keep even an empty session: its /live/[id] page must be able to
        // restart the same run instead of leaving a missing-history page.
        history.setStatus(runId, this.error ? 'failed' : 'done', this.error ?? undefined);
      }
    }
    this.#runId = null;
    this.runId = null;
    this.cleanup();
  }

  /**
   * Releases every session resource; the engine belongs to the session, so it
   * is reported as absent once the session is over.
   */
  cleanup() {
    this.engine = null;
    if (this.#ws) {
      const socket = this.#ws;
      this.#ws = null;
      socket.onopen = null;
      socket.onclose = null;
      socket.onerror = null;
      socket.onmessage = null;
      if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) {
        socket.close();
      }
    }
  }

  /** Stops the microphone and the level meter, keeping the socket open for the final sweep. */
  #stopAudio() {
    this.level = 0;

    if (this.#ticker) {
      clearInterval(this.#ticker);
      this.#ticker = null;
    }
    if (this.#processor) {
      this.#processor.disconnect();
      this.#processor = null;
    }
    if (this.#gain) {
      this.#gain.disconnect();
      this.#gain = null;
    }
    if (this.#source) {
      this.#source.disconnect();
      this.#source = null;
    }
    if (this.#audioCtx) {
      this.#audioCtx.close().catch(() => {});
      this.#audioCtx = null;
    }
    if (this.#stream) {
      this.#stream.getTracks().forEach((track) => track.stop());
      this.#stream = null;
    }
  }
}

/**
 * The /api/live URL with the live options as query parameters, extending the existing
 * ?model= convention. Defaults are omitted so the URL stays short when they are fine.
 */
function liveUrl(model: string): string {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const s = liveOptions.settings;
  const params = [`model=${encodeURIComponent(model)}`];
  if (s.language !== DEFAULT_LIVE_SETTINGS.language) {
    params.push(`language=${encodeURIComponent(s.language)}`);
  }
  if (!s.vadEnabled) {
    params.push('vad=false');
  }
  if (s.sensitivity !== DEFAULT_LIVE_SETTINGS.sensitivity) {
    params.push(`sensitivity=${s.sensitivity}`);
  }
  if (s.minSilenceMs !== DEFAULT_LIVE_SETTINGS.minSilenceMs) {
    params.push(`minSilenceMs=${s.minSilenceMs}`);
  }
  if (s.maxUtteranceMs !== DEFAULT_LIVE_SETTINGS.maxUtteranceMs) {
    params.push(`maxUtteranceMs=${s.maxUtteranceMs}`);
  }
  if (s.partialIntervalMs !== DEFAULT_LIVE_SETTINGS.partialIntervalMs) {
    params.push(`partialIntervalMs=${s.partialIntervalMs}`);
  }
  return `${proto}//${window.location.host}/api/live?${params.join('&')}`;
}

export const live = new LiveState();
