<section class="switching">
  <span class="app-eyebrow">switching</span>
  <p class="app-hint hint">
    One model is resident at a time, and none is loaded until a request needs it. Asking for a
    different model swaps the resident one: the new model loads first, and the old closes only after
    that succeeds - a failed load leaves the previous model active. While a model is held, by a
    transcription or a live session, every other caller queues in order and waits; requests are
    never rejected, they just report that they are waiting.
  </p>
</section>

<style>
  .switching {
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding-top: 22px;
  }

  .hint {
    max-width: 76ch;
  }
</style>
