<script lang="ts">
  import { formatClock } from '#/lib/components/format';
  import type { TranscriptionRun } from '#/lib/transcriptions/history.svelte';

  let { run }: { run: TranscriptionRun } = $props();

  const percent = $derived(Math.max(0, Math.min(100, Math.round(run.progress ?? 0))));
  const processedMs = $derived(
    run.durationMs != null ? Math.round((percent / 100) * run.durationMs) : null
  );
  const label = $derived(
    run.durationMs != null && processedMs != null
      ? `Transcribing… ${percent}% · ${formatClock(processedMs)} / ${formatClock(run.durationMs)}`
      : `Transcribing… ${percent}%`
  );
</script>

<div class="run-progress">
  <div
    class="bar"
    role="progressbar"
    aria-label={`Transcription progress of ${run.displayName}`}
    aria-valuemin={0}
    aria-valuemax={100}
    aria-valuenow={percent}
  >
    <div class="fill" style:width={`${percent}%`}></div>
  </div>
  <p class="label app-mono">{label}</p>
</div>

<style>
  .run-progress {
    display: flex;
    flex-direction: column;
    gap: 7px;
    padding: 4px 2px 14px;
    border-bottom: 1px solid var(--app-line);
  }

  .bar {
    width: 100%;
    height: 4px;
    overflow: hidden;
    background: var(--app-line);
    border-radius: 2px;
  }

  .fill {
    height: 100%;
    background: var(--app-fill);
    border-radius: 2px;
    transition: width var(--app-dur) var(--app-ease);
  }

  .label {
    margin: 0;
    font-size: var(--app-fs-xs);
    letter-spacing: 0.04em;
    color: var(--app-text-2);
  }
</style>
