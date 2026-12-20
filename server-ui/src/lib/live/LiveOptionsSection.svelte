<script lang="ts">
  import Button from '#/lib/components/Button.svelte';
  import Select from '#/lib/components/Select.svelte';
  import Slider from '#/lib/components/Slider.svelte';
  import Switch from '#/lib/components/Switch.svelte';
  import { LANGUAGES } from '#/lib/languages';
  import { liveOptions } from '#/lib/live/liveOptions.svelte';
  import { live } from '#/lib/live/live.svelte';

  const busy = $derived(live.isRecording || live.isConnecting);
</script>

<section class="app-block" role="group" aria-labelledby="live-options">
  <h3 class="app-eyebrow" id="live-options">live options</h3>

  <div class="app-field">
    <span class="app-sub">language</span>
    <Select
      aria-label="Language"
      disabled={busy}
      bind:value={liveOptions.settings.language}
      onchange={() => liveOptions.persist()}
    >
      {#each LANGUAGES as language (language.value)}
        <option value={language.value}>{language.label}</option>
      {/each}
    </Select>
  </div>

  <div class="app-toggle-row">
    <span>Voice activity detection</span>
    <Switch
      pressed={liveOptions.settings.vadEnabled}
      label="Voice activity detection"
      disabled={busy}
      ontoggle={() => liveOptions.update({ vadEnabled: !liveOptions.settings.vadEnabled })}
    />
  </div>

  {#if liveOptions.settings.vadEnabled}
    <div class="app-field">
      <div class="app-field-head">
        <span class="app-sub">speech threshold</span>
        <span class="app-mono app-value">{liveOptions.settings.sensitivity.toFixed(2)}</span>
      </div>
      <Slider
        min="0"
        max="1"
        step="0.05"
        aria-label="Speech threshold"
        title="Higher counts only clear speech; lower also catches quiet or hesitant voices"
        disabled={busy}
        bind:value={liveOptions.settings.sensitivity}
        onchange={() => liveOptions.persist()}
      />
    </div>

    <div class="app-field">
      <div class="app-field-head">
        <span class="app-sub">pause before final</span>
        <span class="app-mono app-value">{liveOptions.settings.minSilenceMs} ms</span>
      </div>
      <Slider
        min="100"
        max="3000"
        step="100"
        aria-label="Pause before final in milliseconds"
        disabled={busy}
        bind:value={liveOptions.settings.minSilenceMs}
        onchange={() => liveOptions.persist()}
      />
    </div>

    <div class="app-field">
      <div class="app-field-head">
        <span class="app-sub">max utterance</span>
        <span class="app-mono app-value">{liveOptions.settings.maxUtteranceMs / 1000} s</span>
      </div>
      <Slider
        min="2000"
        max="60000"
        step="1000"
        aria-label="Maximum utterance length in milliseconds"
        disabled={busy}
        bind:value={liveOptions.settings.maxUtteranceMs}
        onchange={() => liveOptions.persist()}
      />
    </div>
  {/if}

  <div class="app-field">
    <div class="app-field-head">
      <span class="app-sub">partial refresh</span>
      <span class="app-mono app-value">
        {(liveOptions.settings.partialIntervalMs / 1000).toFixed(1)} s
      </span>
    </div>
    <Slider
      min="200"
      max="5000"
      step="100"
      aria-label="Partial refresh interval in milliseconds"
      disabled={busy}
      bind:value={liveOptions.settings.partialIntervalMs}
      onchange={() => liveOptions.persist()}
    />
  </div>

  <Button disabled={busy} onclick={() => liveOptions.reset()}>Restore defaults</Button>
</section>
