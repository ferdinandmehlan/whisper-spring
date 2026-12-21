<script lang="ts">
  import Icon from '#/lib/components/Icon.svelte';
  import IconButton from '#/lib/components/IconButton.svelte';
  import { formatDateTime } from '#/lib/components/format';
  import { options } from '#/lib/transcriptions/options.svelte';
  import { transcription } from '#/lib/transcriptions/transcriptions.svelte';
  import type { TranscriptionRun } from '#/lib/transcriptions/history.svelte';

  let { run }: { run: TranscriptionRun } = $props();
</script>

<div class="run">
  <div class="run-head">
    <div class="run-title">
      <span class="app-eyebrow">run</span>
      <span class="file">{run.displayName}</span>
      <span class="app-chip">{formatDateTime(run.createdAt)}</span>
      {#if run.fileSize}
        <span class="app-chip">{run.fileSize}</span>
      {:else if run.source === 'live'}
        <span class="app-chip">live</span>
      {/if}
      <span class="app-chip">{run.model}</span>
      {#if run.status === 'waiting'}
        <span class="app-chip">waiting for model</span>
      {:else if run.status === 'transcribing'}
        <span class="app-chip">streaming</span>
      {:else if run.status === 'failed'}
        <span class="app-chip">failed</span>
      {/if}
    </div>

    <div class="run-tools">
      <IconButton
        aria-label="Include timestamps"
        aria-pressed={options.settings.includeTimestamps}
        title="Include timestamps in the view and the export"
        onclick={() => options.update({ includeTimestamps: !options.settings.includeTimestamps })}
      >
        <Icon name="clock" size={14} />
      </IconButton>
      <IconButton aria-label="Copy transcript" onclick={() => transcription.copy(run)}>
        <Icon name="copy" size={14} />
      </IconButton>
      <IconButton aria-label="Download transcript" onclick={() => transcription.download(run)}>
        <Icon name="download" size={14} />
      </IconButton>
    </div>
  </div>
  {#if run.prompt}
    <p class="run-prompt">
      <span class="app-eyebrow">prompt</span>
      {run.prompt}
    </p>
  {/if}
</div>

<style>
  .run {
    padding: 20px 2px 12px;
  }

  .run-head {
    display: flex;
    min-width: 0;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }

  .run-title {
    display: flex;
    min-width: 0;
    align-items: center;
    gap: 8px;
  }

  .run-tools {
    display: flex;
    flex: none;
    gap: 2px;
  }

  .file {
    overflow: hidden;
    font-size: var(--app-fs-md);
    font-weight: 500;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .file::before,
  .file::after {
    content: '—';
    font-weight: 400;
    color: var(--app-text-3);
  }

  .file::before {
    margin-right: 6px;
  }

  .file::after {
    margin-left: 6px;
  }

  .run-prompt {
    display: flex;
    align-items: baseline;
    gap: 8px;
    padding-top: 9px;
    font-size: var(--app-fs-md);
    color: var(--app-text-2);
  }
</style>
