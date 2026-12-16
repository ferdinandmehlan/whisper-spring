<script lang="ts">
  import Button from '#/lib/components/Button.svelte';
  import { history } from '#/lib/transcriptions/history.svelte';

  let armed = $state(false);
  let timer: ReturnType<typeof setTimeout> | undefined;

  const click = () => {
    if (!armed) {
      armed = true;
      timer = setTimeout(() => (armed = false), 4000);
      return;
    }
    clearTimeout(timer);
    armed = false;
    history.clear();
  };
</script>

<section id="history" class="app-group">
  <h3 class="app-eyebrow">history</h3>

  <div class="app-row">
    <div class="app-row-label">
      <span class="app-row-title">Saved runs</span>
      <span class="app-row-desc">
        {#if history.runs.length}
          {history.runs.length}
          run{history.runs.length === 1 ? '' : 's'} live in this browser's localStorage — the server keeps
          nothing.
        {:else}
          No transcription runs are saved in this browser yet.
        {/if}
      </span>
    </div>
    <div class="app-row-control">
      <Button onclick={click} disabled={!history.runs.length}>
        {armed ? 'Confirm — delete all' : 'Delete all'}
      </Button>
    </div>
  </div>
</section>
