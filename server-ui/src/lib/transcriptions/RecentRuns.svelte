<script lang="ts">
  import { resolve } from '$app/paths';
  import { page } from '$app/state';
  import Icon from '#/lib/components/Icon.svelte';
  import IconButton from '#/lib/components/IconButton.svelte';
  import { formatDateTime, formatRelative } from '#/lib/components/format';
  import {
    history,
    type RunStatus,
    type TranscriptionRun
  } from '#/lib/transcriptions/history.svelte';

  /** The rail lists what the browser holds: newest first, a handful of rows. */
  const MAX_RECENT = 10;
  const recent = $derived(history.recent.slice(0, MAX_RECENT));

  const activeRunId = $derived.by(() => {
    const parts = page.url.pathname.split('/').filter(Boolean);
    if (!parts[1]) return undefined;
    if (parts[0] === 'transcription' || parts[0] === 'live') return parts[1];
    return undefined;
  });

  const isInFlight = (status: RunStatus) => status === 'transcribing' || status === 'waiting';

  let editingId = $state<string | null>(null);
  let draft = $state('');
  let renameInput = $state<HTMLInputElement | null>(null);

  $effect(() => {
    if (editingId && renameInput) {
      renameInput.focus();
      renameInput.select();
    }
  });

  function startRename(run: TranscriptionRun) {
    editingId = run.id;
    draft = run.displayName;
  }

  function cancelRename() {
    editingId = null;
  }

  function saveRename(run: TranscriptionRun) {
    if (editingId !== run.id) return;
    const displayName = draft.trim();
    if (!displayName) {
      cancelRename();
      return;
    }
    history.renameRun(run.id, displayName);
    editingId = null;
  }

  function onRenameKeydown(event: KeyboardEvent, run: TranscriptionRun) {
    if (event.key === 'Enter') {
      event.preventDefault();
      saveRename(run);
    } else if (event.key === 'Escape') {
      event.preventDefault();
      cancelRename();
    }
  }
</script>

<!-- Past runs of transcription, newest at the top. Only runs the browser
     actually holds are listed; an empty profile shows nothing. -->
<section class="recent" aria-labelledby="recent-head">
  <h2 class="app-eyebrow" id="recent-head">recent</h2>

  {#if recent.length}
    <ul class="recent-list app-scroll">
      {#each recent as run (run.id)}
        <li>
          {#if editingId === run.id}
            <div class="rename">
              <input
                class="rename-input"
                bind:this={renameInput}
                bind:value={draft}
                aria-label={`Rename ${run.displayName}`}
                title="Enter to save, Escape to cancel"
                onkeydown={(event) => onRenameKeydown(event, run)}
                onblur={() => saveRename(run)}
              />
            </div>
          {:else}
            <a
              class="item recent-item"
              class:active={activeRunId === run.id}
              aria-current={activeRunId === run.id ? 'page' : undefined}
              href={run.source === 'live'
                ? resolve('/live/[id]', { id: run.id })
                : resolve('/transcription/[id]', { id: run.id })}
              title={`${run.displayName} · ${formatDateTime(run.createdAt)}`}
            >
              <Icon name={run.source === 'live' ? 'mic' : 'transcribe'} size={15} />
              <span class="label">{run.displayName}</span>
              <span class="time app-mono" class:live={isInFlight(run.status)}>
                {formatRelative(run.createdAt)}
              </span>
            </a>
            <div class="tools">
              <IconButton
                class="edit"
                aria-label={`Rename ${run.displayName}`}
                title={`Rename ${run.displayName}`}
                onclick={() => startRename(run)}
              >
                <Icon name="edit" size={12} />
              </IconButton>
              <IconButton
                class="delete"
                aria-label={`Delete ${run.displayName}`}
                title={`Delete ${run.displayName}`}
                onclick={() => history.remove(run.id)}
              >
                <Icon name="trash" size={12} />
              </IconButton>
            </div>
          {/if}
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

  /* Hover/focus tools replace the date without shifting the row. Both
     buttons remain keyboard accessible through focus-within. */
  .tools {
    position: absolute;
    top: 50%;
    right: 8px;
    transform: translateY(-50%);
    display: flex;
    gap: 2px;
    opacity: 0;
    pointer-events: none;
    transition: opacity var(--app-dur) var(--app-ease);
  }

  li:hover .tools,
  li:focus-within .tools {
    opacity: 1;
    pointer-events: auto;
  }

  li:hover .time,
  li:focus-within .time {
    opacity: 0;
  }

  li:hover .label,
  li:focus-within .label {
    padding-right: 60px;
  }

  li :global(.delete:hover) {
    color: var(--app-danger);
  }

  .rename {
    display: flex;
    flex: 1;
    min-width: 0;
    align-items: center;
    padding: 0 8px;
  }

  .rename-input {
    width: 100%;
    height: 28px;
    padding: 0 8px;
    font-family: var(--app-font);
    font-size: var(--app-fs-md);
    color: var(--app-text);
    background: var(--app-pane-alt);
    border: 1px solid var(--app-control-line);
    border-radius: var(--app-radius-sm);
  }

  @media (max-width: 1024px) {
    .recent {
      display: none;
    }
  }
</style>
