<script lang="ts">
  import Button from '#/lib/components/Button.svelte';
  import Icon from '#/lib/components/Icon.svelte';
  import IconButton from '#/lib/components/IconButton.svelte';
  import { formatBytes } from '#/lib/components/format';
  import { models } from '#/lib/models/models.svelte';
</script>

<section class="available" aria-labelledby="available-head">
  <div class="available-head">
    <h3 class="app-eyebrow" id="available-head">downloadable models</h3>
    <p class="app-hint hint">
      The ggml models the server knows and can fetch from
      <span class="app-mono">whisper.model-download.base-url</span>
      into the model directory. The Silero entry is the voice-activity helper for live transcription -
      it fetches from its own repository and is never a selectable model. One download at a time; a transfer
      only lands as <span class="app-mono">.bin</span> once complete.
    </p>
  </div>

  {#if models.actionError}
    <div class="error" role="alert">
      <Icon name="alert" size={15} />
      <p class="error-text">{models.actionError}</p>
    </div>
  {/if}

  <div class="table-head app-eyebrow">
    <span>model</span>
    <span class="col-size">size</span>
    <span class="col-state">state</span>
  </div>

  <ul class="list" aria-label="downloadable models">
    {#each models.available as model (model.id)}
      {@const inFlight = model.download != null}
      <li class={['row', { downloading: inFlight }]}>
        <div class="col-name">
          <span class="row-title">
            <span class="name app-mono">{model.id}</span>
            {#if model.id.startsWith('ggml-silero-')}
              <span class="app-chip">VAD helper</span>
            {/if}
          </span>
          {#if model.error}
            <span class="row-error app-mono">{model.error}</span>
          {/if}
        </div>
        <span class="col-size app-mono">{formatBytes(model.sizeBytes)}</span>
        <div class="col-state">
          {#if model.installed}
            <span class="app-chip app-chip--solid">installed</span>
          {:else if inFlight && model.download}
            {@const total = model.download.bytesTotal ?? model.sizeBytes}
            {@const percent = total
              ? Math.min(100, Math.round((model.download.bytesDone / total) * 100))
              : null}
            <div
              class="progress"
              role="progressbar"
              aria-label={`download progress of ${model.id}`}
              aria-valuemin={0}
              aria-valuemax={100}
              aria-valuenow={percent}
            >
              <div class="progress-fill" style:width={percent != null ? `${percent}%` : '0%'}></div>
            </div>
            <div class="progress-meta">
              <span class="app-mono meta-text">
                {percent != null ? `${percent}% · ` : ''}{formatBytes(model.download.bytesDone)}
                {total ? ` of ${formatBytes(total)}` : ''}
              </span>
              <IconButton
                class="cancel"
                aria-label={`Cancel download of ${model.id}`}
                onclick={() => models.cancelDownload(model.id)}
              >
                <Icon name="close" size={13} />
              </IconButton>
            </div>
          {:else}
            <div class="state-stack">
              {#if model.error}
                <span class="app-chip chip-failed">failed</span>
              {/if}
              <Button onclick={() => models.download(model.id)}>
                <Icon name="download" size={13} />
                Download
              </Button>
            </div>
          {/if}
        </div>
      </li>
    {:else}
      <li class="empty">
        {#if models.status === 'loading' || models.status === 'idle'}
          <span class="app-mono">fetching…</span>
        {:else}
          <span>Nothing to download.</span>
        {/if}
      </li>
    {/each}
  </ul>
</section>

<style>
  .available {
    display: flex;
    flex-direction: column;
    gap: 10px;
    padding-top: 22px;
  }

  .available-head {
    display: flex;
    flex-direction: column;
    gap: 6px;
  }

  .hint {
    max-width: 76ch;
  }

  .error {
    display: flex;
    gap: 10px;
    padding: 12px 14px;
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

  .table-head {
    display: grid;
    grid-template-columns: minmax(0, 1fr) 80px 210px;
    gap: 12px;
    padding: 0 8px 8px;
    border-bottom: 1px solid var(--app-line);
  }

  .list {
    display: flex;
    flex-direction: column;
  }

  .row {
    display: grid;
    grid-template-columns: minmax(0, 1fr) 80px 210px;
    align-items: center;
    gap: 12px;
    padding: 10px 8px;
    border-bottom: 1px solid var(--app-line);
    transition: background-color var(--app-dur) var(--app-ease);
  }

  .row:hover {
    background: var(--app-hover);
  }

  .col-name {
    display: flex;
    min-width: 0;
    flex-direction: column;
    gap: 2px;
  }

  .row-title {
    display: flex;
    gap: 6px;
    align-items: center;
  }

  .name {
    font-size: var(--app-fs-sm);
    letter-spacing: -0.01em;
  }

  .row-error {
    font-size: var(--app-fs-xs);
    color: var(--app-danger);
    overflow-wrap: anywhere;
  }

  .col-size {
    font-size: var(--app-fs-xs);
    color: var(--app-text-2);
  }

  .col-state {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 5px;
  }

  .state-stack {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 5px;
  }

  .chip-failed {
    color: var(--app-danger);
    border-color: color-mix(in srgb, var(--app-danger) 45%, transparent);
    background: color-mix(in srgb, var(--app-danger) 8%, transparent);
  }

  .progress {
    width: 100%;
    height: 4px;
    overflow: hidden;
    background: var(--app-line);
    border-radius: 2px;
  }

  .progress-fill {
    height: 100%;
    background: var(--app-fill);
    border-radius: 2px;
    transition: width var(--app-dur) var(--app-ease);
  }

  .progress-meta {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    width: 100%;
  }

  .meta-text {
    font-size: var(--app-fs-xs);
    color: var(--app-text-2);
  }

  .progress-meta :global(.cancel) {
    width: 24px;
    height: 24px;
  }

  .empty {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    align-items: baseline;
    padding: 14px 8px;
    font-size: var(--app-fs-md);
    color: var(--app-text-3);
    border-bottom: 1px solid var(--app-line);
  }
</style>
