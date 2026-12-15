<script lang="ts">
  import Select from '#/lib/components/Select.svelte';
  import { models } from '#/lib/models/models.svelte';
  import type { HTMLSelectAttributes } from 'svelte/elements';

  let {
    value = $bindable(''),
    ariaLabel = 'Model',
    disabled = false,
    onchange
  }: {
    value?: string;
    ariaLabel?: string;
    disabled?: boolean;
    onchange?: HTMLSelectAttributes['onchange'];
  } = $props();

  // The only case the select has nothing to offer: the server's catalog is
  // empty, in which case the placeholder stands in for an option-less select.
  // An empty or stale selection is defaulted by the options state.
  let placeholder = $derived(models.status === 'ready' && models.list.length === 0);
</script>

<Select bind:value aria-label={ariaLabel} {disabled} {onchange}>
  {#if placeholder}
    <option value="" disabled>no models available</option>
  {/if}
  {#each models.list as model (model.id)}
    <option value={model.id}>{model.id}</option>
  {/each}
</Select>
