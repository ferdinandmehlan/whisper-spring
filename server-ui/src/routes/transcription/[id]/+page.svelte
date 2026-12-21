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
  import RunHeader from '#/lib/transcriptions/RunHeader.svelte';
  import RunProgress from '#/lib/transcriptions/RunProgress.svelte';
  import SegmentList from '#/lib/transcriptions/SegmentList.svelte';
  import OptionsSection from '#/lib/transcriptions/OptionsSection.svelte';

  useInspector('options', inspector);

  const id = $derived(page.params.id ?? '');
  const run = $derived(history.get(id));

  const statusLeft = $derived(`${run?.status ?? 'missing'} · ${id.slice(0, 8)}`);
  const statusRight = $derived(
    run?.segments.length
      ? `${run.segments.length} segments · ${formatClock(run.segments.at(-1)?.end ?? 0)}`
      : 'no segments'
  );
</script>

{#snippet inspector()}
  <OptionsSection />
{/snippet}

<WorkArea
  crumb={run ? ['transcription', run.displayName] : 'transcription'}
  {statusLeft}
  {statusRight}
>
  {#if run}
    <div class="stage">
      <!-- The header, the progress bar and the error stay fixed at the top;
           only the transcript below scrolls, the way the live page does it. -->
      <div class="fixed">
        <RunHeader {run} />

        {#if run.status === 'transcribing' && run.source === 'file'}
          <RunProgress {run} />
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
        <Icon name="wave" size={20} stroke={1.8} />
      </div>
      <h2 class="missing-title">This run isn't in this browser's history</h2>
      <p class="missing-sub">
        Runs are kept in this browser's localStorage — pick one from the recent list in the sidebar,
        or start a new one from the transcription workspace.
      </p>
      <div class="missing-actions">
        <Button variant="ghost" onclick={() => void goto(resolve('transcription'))}>
          <Icon name="upload" size={14} />
          New transcription
        </Button>
      </div>
    </div>
  {/if}
</WorkArea>

<style>
  /* Same contract as the live stage: the page itself does not scroll — the
     fixed header keeps its place and the transcript pane scrolls instead. */
  .stage {
    display: flex;
    height: 100%;
    overflow: hidden;
    flex-direction: column;
  }

  .fixed {
    flex: none;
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
