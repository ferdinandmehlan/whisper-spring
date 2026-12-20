<script lang="ts">
  import Icon from '#/lib/components/Icon.svelte';
  import IconButton from '#/lib/components/IconButton.svelte';
  import Button from '#/lib/components/Button.svelte';
  import { live } from '#/lib/live/live.svelte.js';

  const hasLines = $derived(live.partial !== null || live.committed.length > 0);

  let scroller: HTMLDivElement;
  /* True while the user is at (or within a few pixels of) the bottom, so new
     lines follow along; scrolling up to read older lines detaches the view. */
  let pinnedToBottom = $state(true);

  function onScroll() {
    if (!scroller) return;
    pinnedToBottom = scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 24;
  }

  /* The transcript grows as fast as the mouth: whenever a line commits or the
     partial refreshes, anchor the newest line to the bottom — but only when
     the reader has not scrolled up to look at older lines. */
  $effect(() => {
    if (pinnedToBottom && (live.partial || live.committed.length > 0)) {
      scroller.scrollTop = scroller.scrollHeight;
    }
  });

  /** 4200 -> 00:04.2, 95300 -> 01:35.3 */
  function formatLineTime(ms: number): string {
    const totalSeconds = ms / 1000;
    const minutes = Math.floor(totalSeconds / 60);
    const seconds = totalSeconds - minutes * 60;
    return `${String(minutes).padStart(2, '0')}:${seconds < 10 ? '0' : ''}${seconds.toFixed(1)}`;
  }
</script>

<div class="stream">
  {#if hasLines}
    <div class="head">
      <span class="app-sub">transcript</span>
      <div class="actions">
        <IconButton
          aria-label="Copy transcript"
          title="Copy transcript"
          onclick={() => navigator.clipboard.writeText(live.transcript.trim())}
        >
          <Icon name="copy" size={14} />
        </IconButton>
        <Button variant="ghost" class="clear" onclick={() => live.clear()}>Clear</Button>
      </div>
    </div>
  {/if}

  <div class="lines app-scroll" bind:this={scroller} onscroll={onScroll}>
    {#each live.committed as line, index (index)}
      <p class="line">
        {#if line.t0 !== null}
          <span class="t app-mono">{formatLineTime(line.t0)}</span>
        {/if}
        {line.text}
      </p>
    {/each}

    {#if live.partial}
      <p class="line partial">
        {#if live.partial.t0 !== null}
          <span class="t app-mono">{formatLineTime(live.partial.t0)}</span>
        {/if}
        {live.partial.text}
        {#if live.isRecording}<span class="caret"></span>{/if}
      </p>
    {/if}

    {#if live.isRecording && !live.partial}
      <span class="caret"></span>
    {/if}
  </div>
</div>

<style>
  .stream {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-height: 0;
    padding-top: 16px;
  }

  /* The only scroll box on the live stage: the meta bar, wave and transport
     stay fixed above it, and the padding keeps the newest line off the floor. */
  .lines {
    flex: 1;
    min-height: 0;
    padding-bottom: 24px;
  }

  .head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 0 8px 6px;
  }

  .actions {
    display: flex;
    align-items: center;
    gap: 4px;
  }

  .actions :global(.clear) {
    height: 26px;
    padding: 0 8px;
    font-size: var(--app-fs-sm);
    font-weight: 400;
    color: var(--app-text-3);
    border-color: transparent;
  }

  .actions :global(.clear:hover) {
    color: var(--app-text);
    border-color: var(--app-line);
  }

  .line {
    padding: 7px 8px;
    font-size: var(--app-fs-lg);
    line-height: 1.65;
    letter-spacing: -0.008em;
    color: var(--app-text-2);
    border-radius: var(--app-radius-sm);
  }

  .line:hover {
    background: var(--app-hover);
  }

  .line:last-of-type {
    color: var(--app-text);
  }

  /* The open utterance: it is still being re-decoded, so it reads faint until it commits. */
  .line.partial {
    color: var(--app-text-3);
  }

  .t {
    margin-right: 10px;
    font-size: var(--app-fs-sm);
    font-weight: 400;
    color: var(--app-text-3);
    font-variant-numeric: tabular-nums;
  }

  .caret {
    display: inline-block;
    width: 6px;
    height: 15px;
    margin: 0 0 2px 3px;
    vertical-align: -3px;
    background: var(--app-text);
    animation: blink 1.1s step-end infinite;
  }

  @keyframes blink {
    50% {
      opacity: 0.25;
    }
  }
</style>
