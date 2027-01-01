<script lang="ts">
  import { page } from '$app/state';
  import { goto } from '$app/navigation';
  import { resolve } from '$app/paths';
  import Icon from '#/lib/components/Icon.svelte';
  import Button from '#/lib/components/Button.svelte';
  import WorkArea from '#/lib/layout/WorkArea.svelte';
  import { useInspector } from '#/lib/layout/inspector.svelte';
  import { formatClock } from '#/lib/components/format';
  import { history } from '#/lib/transcriptions/history.svelte';
  import { live } from '#/lib/live/live.svelte';
  import RunHeader from '#/lib/transcriptions/RunHeader.svelte';
  import SegmentList from '#/lib/transcriptions/SegmentList.svelte';
  import LiveSection from '#/lib/live/LiveSection.svelte';

  useInspector('input', inspector);

  const id = $derived(page.params.id ?? '');
  const run = $derived(history.get(id));

  /** True when this id matches the currently active live session. */
  const isLive = $derived(live.runId === id);
  const isRecording = $derived(isLive && live.isRecording);
  const isConnecting = $derived(isLive && live.isConnecting);
  const anotherSessionActive = $derived((live.isRecording || live.isConnecting) && !isLive);

  const statusLeft = $derived(
    isLive ? `${live.phase} · /api/live` : `${run?.status ?? 'missing'} · ${id.slice(0, 8)}`
  );
  const statusRight = $derived(
    run?.segments.length
      ? `${run.segments.length} segments · ${formatClock(run.segments.at(-1)?.end ?? 0)}`
      : 'no segments'
  );
</script>

{#snippet inspector()}
  <LiveSection />
{/snippet}

<WorkArea crumb={run ? ['live', run.displayName] : 'live'} {statusLeft} {statusRight}>
  {#if run}
    <div class="stage">
      <div class="fixed">
        <RunHeader {run} />

        {#if run.source === 'live'}
          {#if isLive}
            {#if live.waiting}
              <div class="waiting" role="status">
                <Icon name="clock" size={15} />
                <p>
                  Waiting for the model — another client holds it. The open utterance finalizes as
                  soon as it is your turn.
                </p>
              </div>
            {/if}

            {#if live.engine}
              <div class="live-meta">
                <span class="engine app-mono">{live.engine}</span>
              </div>
            {/if}
          {/if}

          <div class="live-controls">
            <button
              class="rec"
              class:recording={isRecording}
              aria-label={isRecording ? 'Stop recording' : 'Start recording'}
              title={isRecording ? 'Stop recording' : 'Start recording'}
              disabled={isConnecting || anotherSessionActive}
              onclick={() => live.toggle(id)}
            >
              {#if isRecording}
                <span class="square"></span>
              {:else}
                <Icon name="mic" size={19} />
              {/if}
            </button>
            {#if isRecording}
              <span class="live-badge">recording</span>
            {/if}
          </div>
        {/if}

        {#if run.status === 'failed'}
          <div class="error" role="alert">
            <Icon name="alert" size={15} />
            <div>
              <p class="error-text">{run.error ?? 'The transcription failed.'}</p>
              {#if run.segments.length}
                <p class="error-hint">What streamed in before the failure is kept below.</p>
              {/if}
            </div>
          </div>
        {/if}
      </div>

      <SegmentList segments={run.segments} status={run.status} />
    </div>
  {:else}
    <div class="missing">
      <div class="missing-icon">
        <Icon name="mic" size={20} stroke={1.8} />
      </div>
      <h2 class="missing-title">This live session isn't in this browser's history</h2>
      <p class="missing-sub">
        Sessions are kept in this browser's localStorage — pick one from the recent list in the
        sidebar, or start a new one from the live workspace.
      </p>
      <div class="missing-actions">
        <Button variant="ghost" onclick={() => void goto(resolve('live'))}>
          <Icon name="mic" size={14} />
          New live session
        </Button>
      </div>
    </div>
  {/if}
</WorkArea>

<style>
  .stage {
    display: flex;
    height: 100%;
    overflow: hidden;
    flex-direction: column;
  }

  .fixed {
    flex: none;
  }

  .live-controls {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8px;
    padding: 18px 0 4px;
    border-bottom: 1px solid var(--app-line);
  }

  .waiting {
    display: flex;
    gap: 10px;
    max-width: 76ch;
    padding: 10px 14px;
    margin-bottom: 14px;
    font-size: var(--app-fs-sm);
    line-height: 1.5;
    background: var(--app-pane-alt);
    border: 1px solid var(--app-line);
    border-radius: var(--app-radius-sm);
  }

  .waiting :global(svg) {
    flex: none;
    margin-top: 2px;
    color: var(--app-text-3);
  }

  .live-meta {
    display: flex;
    align-items: baseline;
    padding: 4px 2px 10px;
  }

  .engine {
    padding: 2px 7px;
    font-size: var(--app-fs-sm);
    color: var(--app-text-3);
    border: 1px solid var(--app-line);
    border-radius: 99px;
  }

  .rec {
    display: grid;
    width: 52px;
    height: 52px;
    flex: none;
    place-items: center;
    color: var(--app-on-fill);
    background: var(--app-fill);
    border: 0;
    border-radius: 50%;
    cursor: pointer;
    transition: opacity var(--app-dur) var(--app-ease);
  }

  .rec:hover:not(:disabled) {
    opacity: 0.85;
  }

  .rec:disabled {
    cursor: progress;
    opacity: 0.45;
  }

  .rec.recording {
    box-shadow:
      0 0 0 3px var(--app-pane),
      0 0 0 4px var(--app-line-strong);
  }

  .square {
    width: 13px;
    height: 13px;
    background: var(--app-on-fill);
    border-radius: 2px;
  }

  .live-badge {
    padding: 3px 10px;
    font-size: var(--app-fs-sm);
    color: var(--app-text-2);
    background: var(--app-pane-alt);
    border: 1px solid var(--app-line);
    border-radius: 99px;
  }

  .error {
    display: flex;
    gap: 10px;
    margin-bottom: 18px;
    padding: 12px 14px;
    color: var(--app-text);
    background: color-mix(in srgb, var(--app-danger) 8%, transparent);
    border: 1px solid color-mix(in srgb, var(--app-danger) 45%, transparent);
    border-radius: var(--app-radius-sm);
  }

  .error :global(svg) {
    flex: none;
    margin-top: 2px;
    color: var(--app-danger);
  }

  .error-text {
    font-size: var(--app-fs-md);
    line-height: 1.5;
  }

  .error-hint {
    padding-top: 4px;
    font-size: var(--app-fs-sm);
    line-height: 1.5;
    color: var(--app-text-3);
  }

  .missing {
    display: flex;
    flex: 1;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 12px;
    min-height: 60%;
    padding: 40px 24px;
    text-align: center;
  }

  .missing-icon {
    display: grid;
    width: 42px;
    height: 42px;
    place-items: center;
    border: 1px solid var(--app-line);
    border-radius: 10px;
  }

  .missing-title {
    font-size: var(--app-fs-xl);
    font-weight: 500;
    letter-spacing: -0.02em;
  }

  .missing-sub {
    max-width: 420px;
    font-size: var(--app-fs-md);
    line-height: 1.6;
    color: var(--app-text-3);
  }

  .missing-actions {
    display: flex;
    gap: 8px;
    padding-top: 4px;
  }
</style>
