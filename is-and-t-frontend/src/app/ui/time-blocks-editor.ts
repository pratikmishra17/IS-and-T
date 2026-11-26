import { Component, computed, input, model } from '@angular/core';
import {
  ALL_DAYS,
  Day,
  TimeBlock,
  WEEKDAYS,
  dayName,
  totalHours,
  timeOptions,
} from '../services/schedule';

/**
 * Edits a list of weekly time blocks (day, start, end), with a running total of hours.
 * Two-way bound with model(): the parent writes [(blocks)]="shifts" and both always hold the
 * same list. Each change creates a new list, so signals and computed() values notice it.
 */
@Component({
  selector: 'app-time-blocks-editor',
  template: `
    <!-- Phones: the day on its own line, the times below it. From sm (640px) up: one line. -->
    <div class="space-y-3 sm:space-y-2">
      @for (block of blocks(); track $index; let i = $index) {
        <div class="flex flex-wrap items-center gap-2 sm:flex-nowrap">
          <label class="sr-only" [for]="idPrefix() + '-day-' + i">Day</label>
          <select
            [id]="idPrefix() + '-day-' + i"
            class="glass-input w-full rounded-xl px-2 py-2 text-sm sm:w-auto sm:min-w-0 sm:flex-1"
            [value]="block.day"
            (change)="update(i, 'day', $any($event.target).value)"
          >
            <!-- [selected] on the option, not only [value] on the select: the select's value is set
                 before these options exist, so on its own it falls back to the first day. -->
            @for (day of days(); track day) {
              <option [value]="day" [selected]="day === block.day">{{ label(day) }}</option>
            }
          </select>
          <label class="sr-only" [for]="idPrefix() + '-start-' + i">Start</label>
          <select
            [id]="idPrefix() + '-start-' + i"
            class="glass-input min-w-0 flex-1 rounded-xl px-2 py-2 text-sm sm:w-32 sm:flex-none"
            (change)="update(i, 'start', $any($event.target).value)"
          >
            @for (t of timeOptions(block.start); track t.value) {
              <option [value]="t.value" [selected]="t.value === block.start">{{ t.label }}</option>
            }
          </select>
          <span class="text-slate-400" aria-hidden="true">–</span>
          <label class="sr-only" [for]="idPrefix() + '-end-' + i">End</label>
          <select
            [id]="idPrefix() + '-end-' + i"
            class="glass-input min-w-0 flex-1 rounded-xl px-2 py-2 text-sm sm:w-32 sm:flex-none"
            (change)="update(i, 'end', $any($event.target).value)"
            [attr.aria-invalid]="block.end <= block.start"
          >
            @for (t of timeOptions(block.end); track t.value) {
              <option [value]="t.value" [selected]="t.value === block.end">{{ t.label }}</option>
            }
          </select>
          <button
            type="button"
            class="icon-button shrink-0"
            [attr.aria-label]="'Remove ' + label(block.day) + ' ' + block.start"
            (click)="remove(i)"
          >
            ✕
          </button>
        </div>
      }
      @if (blocks().length === 0) {
        <p class="text-sm text-slate-500">{{ emptyText() }}</p>
      }
    </div>
    <div class="mt-2 flex items-center justify-between">
      <button
        type="button"
        class="text-sm font-medium text-teal-900 hover:underline"
        (click)="add()"
      >
        + {{ addLabel() }}
      </button>
      @if (showTotal() && blocks().length > 0) {
        <span
          class="text-sm"
          [class.font-semibold]="overLimit()"
          [class.over-limit]="overLimit()"
          [class.text-slate-600]="!overLimit()"
          >{{ hours() }} h a week
          @if (limit()) {
            of {{ limit() }} h
          }
          @if (overLimit()) {
            · over the limit
          }
        </span>
      }
    </div>
  `,
})
export class TimeBlocksEditor {
  /** The choices for every time field: quarter hours, labelled \"9:30 AM\". */
  protected readonly timeOptions = timeOptions;
  readonly blocks = model.required<TimeBlock[]>();
  readonly weekdaysOnly = input(false);
  readonly addLabel = input('Add a time');
  readonly emptyText = input('Nothing yet.');
  readonly showTotal = input(true);
  /** The semester's weekly hour limit, if any: the total turns red above it. */
  readonly limit = input<number | null>(null);
  /** Makes each input's id unique when several editors are on one page. */
  readonly idPrefix = input('block');

  protected readonly days = computed<Day[]>(() => (this.weekdaysOnly() ? WEEKDAYS : ALL_DAYS));
  protected readonly hours = computed(() => Math.round(totalHours(this.blocks()) * 10) / 10);
  protected readonly overLimit = computed(
    () => this.limit() !== null && this.hours() > this.limit()!,
  );
  protected readonly label = dayName;

  protected add(): void {
    const last = this.blocks().at(-1);
    this.blocks.set([
      ...this.blocks(),
      last ? { ...last } : { day: 'MONDAY', start: '09:00', end: '12:00' },
    ]);
  }

  protected remove(index: number): void {
    this.blocks.set(this.blocks().filter((_, i) => i !== index));
  }

  protected update(index: number, field: keyof TimeBlock, value: string): void {
    this.blocks.set(
      this.blocks().map((block, i) => (i === index ? { ...block, [field]: value } : block)),
    );
  }
}
