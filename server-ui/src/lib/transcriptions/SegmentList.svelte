<script lang="ts">
  import { formatClock } from '#/lib/components/format';
  import { options } from '#/lib/transcriptions/options.svelte';
  import type { RunStatus } from '#/lib/transcriptions/history.svelte';
  import type { TranscriptionSegment } from '#/lib/transcriptions/transcriptions.svelte';

  let { segments, status }: { segments: TranscriptionSegment[]; status: RunStatus } = $props();

  let scroller: HTMLDivElement;
  /* True while the user is at (or within a few pixels of) the bottom, so new
     segments follow along; scrolling up to read older ones detaches the view. */
  let pinnedToBottom = $state(true);

  function onScroll() {
    if (!scroller) return;
    pinnedToBottom = scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 24;
  }

  /* Segments stream in while a run transcribes: whenever one arrives, anchor
     the newest to the bottom — but only when the reader has not scrolled up
     to look at older ones. Same contract as the live transcript. */
  $effect(() => {
    if (pinnedToBottom && segments.length > 0 && scroller) {
      scroller.scrollTop = scroller.scrollHeight;
    }
  });
</script>

<div class="segments app-scroll" bind:this={scroller} onscroll={onScroll}>
  {#if segments.length}
    <div class={['list', { stamped: options.settings.includeTimestamps }]}>
      {#each segments as segment, index (index)}
        <article class="segment">
          {#if options.settings.includeTimestamps}
            <span class="ts app-mono">{formatClock(segment.start)}</span>
          {/if}
          <p class="text">{segment.text.trim()}</p>
        </article>
      {/each}
    </div>
  {:else if status === 'waiting'}
    <p class="waiting app-mono">waiting for a free model…</p>
  {:else if status === 'transcribing'}
    <p class="waiting app-mono">waiting for the first segment…</p>
  {/if}
</div>

<style>
  /* The only scroll box on the run page: the run header, progress bar and
     error stay fixed above it, and the padding keeps the newest segment off
     the floor. */
  .segments {
    flex: 1;
    min-height: 0;
    padding-bottom: 24px;
    border-top: 1px solid var(--app-line);
  }

  .list {
    display: flex;
    flex-direction: column;
  }

  .segment {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
    padding: 11px 2px;
    border-bottom: 1px solid var(--app-line);
    transition: background-color var(--app-dur) var(--app-ease);
  }

  .segment:hover {
    background: var(--app-hover);
  }

  .list.stamped .segment {
    grid-template-columns: 56px minmax(0, 1fr);
  }

  .ts {
    padding-top: 3px;
    font-size: var(--app-fs-xs);
    color: var(--app-text-3);
  }

  .text {
    font-size: var(--app-fs-lg);
    line-height: 1.65;
    letter-spacing: -0.008em;
    color: var(--app-text-2);
  }

  .waiting {
    padding: 14px 2px;
    font-size: var(--app-fs-xs);
    letter-spacing: 0.04em;
    color: var(--app-text-3);
  }
</style>
