<script lang="ts">
  import { live } from '#/lib/live/live.svelte';
  import { formatClock } from '#/lib/components/format';
</script>

<div class="meta">
  <div class="elapsed app-mono">{formatClock(live.elapsedMs)}</div>
  {#if live.engine}
    <span class="engine app-mono" title="Transcription engine">
      {live.engine}
    </span>
  {/if}
</div>

<style>
  .meta {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    padding: 4px 2px 14px;
  }

  .elapsed {
    font-size: var(--app-fs-display);
    font-weight: 300;
    letter-spacing: -0.03em;
    font-variant-numeric: tabular-nums;
  }

  .engine {
    padding: 2px 7px;
    font-size: var(--app-fs-sm);
    color: var(--app-text-3);
    border: 1px solid var(--app-line);
    border-radius: 99px;
  }
</style>
