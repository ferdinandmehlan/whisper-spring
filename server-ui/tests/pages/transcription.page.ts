import type { Locator, Page } from '@playwright/test';
import { WorkspacePage } from './workspace.page';

/**
 * The transcription view: the drop card, the options inspector (shared with
 * the run page), the recent-runs list, and the run page's header, segments and
 * export controls.
 */
export class TranscriptionPage extends WorkspacePage {
  // Workspace
  readonly fileInput: Locator;
  readonly dropTitle: Locator;
  readonly formats: Locator;
  readonly browseFiles: Locator;
  readonly fileChip: Locator;
  readonly fileName: Locator;
  readonly fileSize: Locator;
  readonly removeFile: Locator;
  readonly prompt: Locator;
  readonly changeFile: Locator;
  readonly transcribe: Locator;
  readonly submitError: Locator;

  // Options inspector
  readonly model: Locator;
  readonly modelHint: Locator;
  readonly language: Locator;
  readonly translate: Locator;
  readonly temperature: Locator;
  readonly bestCandidates: Locator;
  readonly maxContext: Locator;
  readonly restoreDefaults: Locator;

  // Run page
  readonly runTitle: Locator;
  readonly runChips: Locator;
  readonly waitingChip: Locator;
  readonly waitingForModel: Locator;
  readonly waitingForSegment: Locator;
  readonly runProgress: Locator;
  readonly progressBar: Locator;
  readonly progressLabel: Locator;
  readonly runError: Locator;
  readonly includeTimestamps: Locator;
  readonly copyTranscript: Locator;
  readonly downloadTranscript: Locator;
  readonly segmentsPane: Locator;
  readonly segments: Locator;
  readonly firstSegment: Locator;
  readonly timestamps: Locator;
  readonly missingTitle: Locator;
  readonly newTranscription: Locator;

  constructor(page: Page) {
    super(page);
    const p = page;

    this.fileInput = p.locator('input[type=file]');
    this.dropTitle = p.getByRole('heading', { name: 'Drop audio to transcribe' });
    this.formats = p.getByText('wav · mp3 · m4a · flac · ogg');
    this.browseFiles = p.getByRole('button', { name: 'Browse files' });
    this.fileChip = p.locator('.file-chip');
    this.fileName = this.fileChip.locator('.file-name');
    this.fileSize = this.fileChip.locator('.size');
    this.removeFile = p.getByRole('button', { name: 'Remove file' });
    this.prompt = p.getByRole('textbox', { name: 'Transcription prompt' });
    this.changeFile = p.getByRole('button', { name: 'Change file' });
    this.transcribe = p.getByRole('button', { name: 'Transcribe', exact: true });
    this.submitError = p.getByRole('alert');

    this.model = p.getByRole('combobox', { name: 'Model' });
    this.modelHint = p.getByText('required — pick a model before transcribing');
    this.language = p.getByRole('combobox', { name: 'Language' });
    this.translate = p.getByRole('button', { name: 'Translate to English' });
    this.temperature = p.getByRole('slider', { name: 'Temperature', exact: true });
    this.bestCandidates = p.getByRole('combobox', { name: 'Best candidates' });
    this.maxContext = p.getByRole('spinbutton', { name: 'Max context tokens' });
    this.restoreDefaults = p.getByRole('button', { name: 'Restore defaults' });

    this.runTitle = p.locator('.run .file');
    this.runChips = p.locator('.run .app-chip');
    this.waitingChip = p.locator('.app-chip').filter({ hasText: 'waiting for model' });
    this.waitingForModel = p.getByText('waiting for a free model…');
    this.waitingForSegment = p.getByText('waiting for the first segment…');
    this.runProgress = p.locator('.run-progress');
    this.progressBar = this.runProgress.getByRole('progressbar');
    this.progressLabel = this.runProgress.locator('.label');
    this.runError = p.getByRole('alert');
    this.includeTimestamps = p.getByRole('button', { name: 'Include timestamps' });
    this.copyTranscript = p.getByRole('button', { name: 'Copy transcript' });
    this.downloadTranscript = p.getByRole('button', { name: 'Download transcript' });
    this.segmentsPane = p.locator('.segments');
    this.segments = p.locator('.segment');
    this.firstSegment = p.locator('.segment .text').first();
    this.timestamps = p.locator('.segment .ts');
    this.missingTitle = p.getByRole('heading', {
      name: "This run isn't in this browser's history"
    });
    this.newTranscription = p.getByRole('button', { name: 'New transcription' });
  }

  async open(): Promise<void> {
    await this.page.goto('/transcription');
  }

  async openRun(id: string): Promise<void> {
    await this.page.goto(`/transcription/${id}`);
  }

  /** Sets the hidden file input and waits until the chip has rendered it. */
  async attachAudio(file: string): Promise<void> {
    await this.fileInput.setInputFiles(file);
    await this.fileChip.waitFor();
  }

  async selectModel(modelId: string): Promise<void> {
    await this.model.selectOption(modelId);
  }
}
