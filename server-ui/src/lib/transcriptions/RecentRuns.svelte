<script lang="ts">
  import { resolve } from '$app/paths';
  import { page } from '$app/state';
  import Icon from '#/lib/components/Icon.svelte';
  import IconButton from '#/lib/components/IconButton.svelte';
  import { formatDateTime, formatRelative } from '#/lib/components/format';
  import { history, type RunStatus } from '#/lib/transcriptions/history.svelte';

  /** The rail lists what the browser holds: newest first, a handful of rows. */
  const MAX_RECENT = 10;
  const recent = $derived(history.recent.slice(0, MAX_RECENT));

  const activeRunId = $derived.by(() => {
    const parts = page.url.pathname.split('/').filter(Boolean);
    return parts[0] === 'transcription' && parts[1] ? parts[1] : undefined;
  });

  const isLive = (status: RunStatus) => status === 'transcribing' || status === 'waiting';
</script>

<!-- Past runs of transcription, newest at the top. Only runs the browser
     actually holds are listed; an empty profile shows nothing. -->
<section class="recent" aria-labelledby="recent-head">
  <h2 class="app-eyebrow" id="recent-head">recent</h2>

  {#if recent.length}
    <ul class="recent-list app-scroll">
      {#each recent as run (run.id)}
        <li>
          <a
            class="item recent-item"
            class:active={activeRunId === run.id}
            aria-current={activeRunId === run.id ? 'page' : undefined}
            href={resolve('/transcription/[id]', { id: run.id })}
            title={`${run.fileName} · ${formatDateTime(run.createdAt)}`}
          >
            <Icon name="transcribe" size={15} />
            <span class="label">{run.fileName}</span>
            <span class="time app-mono" class:live={isLive(run.status)}>
              {formatRelative(run.createdAt)}
            </span>
          </a>
          <IconButton
            class="delete"
            aria-label={`Delete ${run.fileName}`}
            title={`Delete ${run.fileName}`}
            onclick={() => history.remove(run.id)}
          >
            <Icon name="trash" size={12} />
          </IconButton>
        </li>
      {/each}
    </ul>
  {/if}
</section>

<style>
  .recent {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 8px;
    min-height: 0;
    padding: 14px 0 0;
  }

  /* The box breathes only at its top; the title carries its own inset so
     rows can span the rail edge-to-edge like the nav above them. */
  #recent-head {
    padding-left: 8px;
  }

  .recent-list {
    display: flex;
    min-height: 0;
    flex-direction: column;
    gap: 1px;
    margin: 0;
    padding: 0;
    overflow-y: auto;
    list-style: none;
  }

  .recent-list li {
    position: relative;
    display: flex;
    align-items: center;
    border-radius: var(--app-radius-sm);
  }

  .item {
    display: flex;
    flex: 1;
    min-width: 0;
    align-items: center;
    gap: 9px;
    height: 32px;
    padding: 0 8px;
    font-size: var(--app-fs-md);
    color: var(--app-text-2);
    text-align: left;
    text-decoration: none;
    background: transparent;
    border: 0;
    border-radius: var(--app-radius-sm);
    cursor: pointer;
    transition:
      background-color var(--app-dur) var(--app-ease),
      color var(--app-dur) var(--app-ease);
  }

  .item:hover {
    color: var(--app-text);
    background: var(--app-hover);
  }

  .item.active {
    color: var(--app-text);
    background: var(--app-active);
  }

  .item.active :global(svg) {
    color: var(--app-text);
  }

  .label {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .time {
    flex: none;
    font-size: var(--app-fs-2xs);
    color: var(--app-text-3);
    transition: opacity var(--app-dur) var(--app-ease);
  }

  .time.live {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    color: var(--app-text-2);
  }

  .time.live::before {
    content: '';
    width: 4px;
    height: 4px;
    flex: none;
    border-radius: 50%;
    background: var(--app-fill);
    animation: recent-pulse 1.8s ease-in-out infinite;
  }

  @keyframes recent-pulse {
    0%,
    100% {
      opacity: 1;
    }

    50% {
      opacity: 0.25;
    }
  }

  /* Bare trash that swaps in for the date once the row is hovered or
     focused: same spot, same size class, no layout shift — just an icon,
     like every other icon button around here. The 8px right offset keeps
     it flush with the date's right edge (and the nav's kbd). */
  li :global(.delete) {
    position: absolute;
    top: 50%;
    right: 8px;
    transform: translateY(-50%);
    width: 22px;
    height: 22px;
    opacity: 0;
    pointer-events: none;
    transition:
      opacity var(--app-dur) var(--app-ease),
      background-color var(--app-dur) var(--app-ease),
      color var(--app-dur) var(--app-ease),
      border-color var(--app-dur) var(--app-ease);
  }

  /* The date yields its place instead of sitting under the trash. */
  li:hover .time,
  li:focus-within .time {
    opacity: 0;
  }

  li:hover :global(.delete),
  li:focus-within :global(.delete) {
    opacity: 1;
    pointer-events: auto;
  }

  li :global(.delete:hover) {
    color: var(--app-danger);
  }

  @media (max-width: 1024px) {
    .recent {
      display: none;
    }
  }
</style>
