import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  ElementRef,
  OnInit,
  computed,
  effect,
  input,
  model,
  signal,
  viewChild,
} from '@angular/core';
import {
  Day,
  TimeBlock,
  WEEKDAYS,
  addOnDays,
  clock,
  dayName,
  durationText,
  mergeShifts,
  minutes,
  overlaps,
  totalHours,
  timeOptions,
} from '../services/schedule';

/** Each row of the grid is half an hour; dragging snaps to it. */
const SLOT = 30;
/** Height of one half-hour row, in pixels. */
const ROW_PX = 22;

/** What a drag in progress is doing. Times are minutes after midnight. */
type Drag =
  | { mode: 'paint'; day: Day; anchor: number; current: number }
  | {
      mode: 'move' | 'top' | 'bottom';
      index: number;
      originY: number;
      from: number;
      to: number;
      start: number;
      end: number;
      moved: boolean;
    };

/**
 * A student's regular weekly shifts, in two tabs:
 * - Calendar: a week grid (Mon–Fri, half-hour rows) to paint on. Drag down an empty column to add
 *   a shift, drag a shift to move it, drag its top or bottom edge to resize it. Clicking shifts
 *   selects them (several at once); every selected shift is listed underneath to edit or delete.
 *   The student's classes (hatched) and the hours they asked for (amber) are drawn underneath, so
 *   shifts can be painted around them.
 * - Type: pick several days and one time range to add them all at once, and edit every shift as a row.
 *
 * Two-way bound like TimeBlocksEditor: [(blocks)]="shifts". Every change goes through
 * mergeShifts, so overlapping or touching shifts on a day become one.
 */
@Component({
  selector: 'app-shift-week-editor',
  imports: [NgTemplateOutlet],
  template: `
    <div class="flex flex-wrap items-center justify-between gap-2">
      @if (!calendarOnly() && !readonly()) {
        <div
          role="tablist"
          [attr.aria-label]="'How to set ' + nouns()"
          class="inline-flex gap-1 rounded-2xl border border-white/60 bg-white/30 p-1"
        >
          <button
            type="button"
            role="tab"
            class="rounded-xl px-4 py-1.5 text-sm font-medium"
            [class.nav-item-active]="mode() === 'calendar'"
            [class.text-slate-700]="mode() !== 'calendar'"
            [attr.aria-selected]="mode() === 'calendar'"
            (click)="mode.set('calendar')"
          >
            Calendar
          </button>
          <button
            type="button"
            role="tab"
            class="rounded-xl px-4 py-1.5 text-sm font-medium"
            [class.nav-item-active]="mode() === 'type'"
            [class.text-slate-700]="mode() !== 'type'"
            [attr.aria-selected]="mode() === 'type'"
            (click)="mode.set('type')"
          >
            Type
          </button>
        </div>
      } @else {
        <span></span>
      }
      @if (showTotal()) {
        <p
          class="text-sm"
          [class.font-semibold]="overLimit()"
          [class.over-limit]="overLimit()"
          [class.text-slate-700]="!overLimit()"
        >
          <span class="font-semibold">{{ hours() }} h</span> a week
          @if (limit()) {
            <span [class.text-slate-500]="!overLimit()"> of {{ limit() }} h</span>
          }
          @if (overLimit()) {
            · over the limit
          }
        </p>
      }
    </div>

    @if (mode() === 'calendar' || calendarOnly() || readonly()) {
      @if (fullLegend()) {
        <div class="mt-3 rounded-xl bg-white/40 px-3 py-2">
          <p class="text-xs font-semibold text-slate-800">What the colours mean</p>
          <ul class="mt-1 grid gap-x-4 gap-y-1 text-xs text-slate-600 sm:grid-cols-2">
            <li class="flex items-center gap-2">
              <span class="shift-block inline-block h-3.5 w-6 shrink-0 rounded"></span> Shift you’re
              setting
            </li>
            <li class="flex items-center gap-2">
              <span class="shift-class inline-block h-3.5 w-6 shrink-0 rounded"></span> Student’s
              class (can’t work)
            </li>
            <li class="flex items-center gap-2">
              <span
                class="inline-block h-3.5 w-6 shrink-0 rounded border border-dashed border-amber-500 bg-amber-200/40"
              ></span>
              Hours the student asked for
            </li>
            <li class="flex items-center gap-2">
              <span class="shift-block clash inline-block h-3.5 w-6 shrink-0 rounded"></span> Shift
              that overlaps a class
            </li>
          </ul>
        </div>
      }
      <p class="mt-3 flex flex-wrap items-center gap-3 text-xs text-slate-500" aria-hidden="true">
        @if (!fullLegend()) {
          <span class="flex items-center gap-1"
            ><span
              class="shift-block inline-block size-3 rounded"
              [class.tone-class]="tone() === 'class'"
              [class.tone-preferred]="tone() === 'preferred'"
            ></span>
            {{ capital(noun()) }}</span
          >
          @if (classes().length > 0) {
            <span class="flex items-center gap-1"
              ><span class="shift-class inline-block size-3 rounded"></span> Class</span
            >
          }
          @if (preferred().length > 0) {
            <span class="flex items-center gap-1"
              ><span
                class="inline-block size-3 rounded border border-dashed border-amber-500 bg-amber-200/40"
              ></span>
              {{ backgroundLabel() }}</span
            >
          }
        }
        <span class="ml-auto">{{ caption() }}</span>
      </p>

      <!-- The grid: a fixed height that scrolls, with the day names kept in view -->
      <div class="mt-2 select-none rounded-2xl border border-white/70 bg-white/40">
        <div
          class="grid gap-x-1 border-b border-slate-200/70 px-2 pt-2"
          [style.grid-template-columns]="columns()"
        >
          <div></div>
          @for (day of cols(); track day) {
            <div
              class="pb-1.5 text-center text-xs font-semibold uppercase tracking-wider text-slate-500"
            >
              {{ dayLabels()[day] ?? short(day) }}
              @if (day === today()) {
                <span class="badge badge-solid ml-1 normal-case tracking-normal">{{
                  todayLabel()
                }}</span>
              }
            </div>
          }
        </div>
        <div #scroller class="max-h-[26rem] overflow-y-auto px-2 pb-2 pt-2">
          <div class="grid gap-x-1" [style.grid-template-columns]="columns()">
            <div class="relative" [style.height.px]="height()" aria-hidden="true">
              @for (hour of hourMarks(); track hour) {
                <span
                  class="absolute right-1.5 -translate-y-1/2 text-[0.65rem] tabular-nums text-slate-500"
                  [style.top.px]="y(hour)"
                  >{{ hourLabel(hour) }}</span
                >
              }
            </div>

            @for (day of cols(); track day) {
              <div
                #column
                class="shift-column relative rounded-lg"
                [class.cursor-crosshair]="!readonly() && (!onlyDay() || onlyDay() === day)"
                [style.height.px]="height()"
                [style.background-size]="'100% ' + rowPx * 2 + 'px'"
                (pointerdown)="!readonly() && paintStart($event, day, column)"
                (pointermove)="pointerMove($event, column)"
                (pointerup)="pointerUp()"
                (pointercancel)="drag.set(null)"
              >
                @if (day === today()) {
                  <div
                    class="pointer-events-none absolute inset-0 rounded-lg bg-teal-400/15 ring-1 ring-teal-500/60"
                  ></div>
                }
                @for (block of on(classes(), day); track $index) {
                  <div
                    class="shift-class pointer-events-none absolute inset-x-0.5 rounded-md"
                    [style.top.px]="y(block.start)"
                    [style.height.px]="span(block)"
                    [title]="'Class ' + block.start + '–' + block.end"
                  ></div>
                }
                @for (block of on(preferred(), day); track $index) {
                  @if (readonly() && block.label) {
                    <!-- A task on a real week: on top of the shift, as wide as it, with its whole name -->
                    <div
                      class="task-card absolute inset-x-1 z-10 rounded-lg px-1.5 py-1 text-[0.68rem] leading-4"
                      [style.top.px]="y(block.start)"
                      [style.min-height.px]="span(block)"
                    >
                      <span class="block break-words font-semibold text-slate-900">{{
                        block.label
                      }}</span>
                      <span class="block tabular-nums text-slate-500"
                        >{{ block.start }} · {{ duration(block.start, block.end) }}</span
                      >
                    </div>
                  } @else {
                    <div
                      class="pointer-events-none absolute inset-x-0.5 overflow-hidden rounded-md border border-dashed border-amber-500 bg-amber-200/30 px-1 text-[0.65rem] leading-4 text-amber-950"
                      [style.top.px]="y(block.start)"
                      [style.height.px]="span(block)"
                      [title]="backgroundLabel() + ' ' + block.start + '–' + block.end"
                    >
                      @if (block.label) {
                        {{ block.label }}
                      }
                    </div>
                  }
                }
                @for (item of shown(); track item.index) {
                  @if (item.block.day === day && readonly()) {
                    <div
                      class="shift-block absolute inset-x-1 cursor-default overflow-hidden rounded-lg px-1.5 text-[0.7rem] font-semibold leading-[1.35rem] text-white"
                      [class.tone-class]="tone() === 'class'"
                      [class.tone-preferred]="tone() === 'preferred'"
                      [class.border-dashed]="item.block.label === 'Extra'"
                      [style.top.px]="y(item.block.start)"
                      [style.height.px]="span(item.block)"
                    >
                      {{ item.block.label ? item.block.label + ' ' : '' }}{{ item.block.start }}–{{
                        item.block.end
                      }}
                    </div>
                  } @else if (item.block.day === day) {
                    <button
                      type="button"
                      data-shift
                      class="shift-block absolute inset-x-1 overflow-hidden rounded-lg px-1.5 text-left text-[0.7rem] font-semibold leading-[1.35rem] text-white"
                      [class.clash]="item.clash"
                      [class.is-selected]="item.selected"
                      [class.tone-class]="tone() === 'class'"
                      [class.tone-preferred]="tone() === 'preferred'"
                      [style.top.px]="y(item.block.start)"
                      [style.height.px]="span(item.block)"
                      [attr.aria-label]="
                        label(item.block.day) +
                        ' ' +
                        noun() +
                        ', ' +
                        item.block.start +
                        ' to ' +
                        item.block.end +
                        (item.clash ? ', overlaps a class' : '')
                      "
                      [attr.aria-pressed]="item.selected"
                      (pointerdown)="grab($event, item.index, 'move', column)"
                      (click)="toggle(item.index)"
                      (keydown.delete)="remove([item.index])"
                      (keydown.backspace)="remove([item.index])"
                    >
                      <span
                        class="group/edge absolute inset-x-0 -top-1 flex h-3 cursor-ns-resize justify-center"
                        title="Drag to change the start"
                        (pointerdown)="grab($event, item.index, 'top', column)"
                        ><span
                          class="mt-1 h-1 w-6 rounded-full bg-white/70 group-hover/edge:bg-white"
                        ></span
                      ></span>
                      {{ item.block.start }}–{{ item.block.end }}
                      <span
                        class="group/edge absolute inset-x-0 -bottom-1 flex h-3 cursor-ns-resize items-end justify-center"
                        title="Drag to change the end"
                        (pointerdown)="grab($event, item.index, 'bottom', column)"
                        ><span
                          class="mb-1 h-1 w-6 rounded-full bg-white/70 group-hover/edge:bg-white"
                        ></span
                      ></span>
                    </button>
                  }
                }
                @if (painting(); as paint) {
                  @if (paint.day === day) {
                    <div
                      class="pointer-events-none absolute inset-x-1 rounded-lg border-2 border-dashed border-teal-600 bg-teal-200/40 px-1.5 text-[0.7rem] font-semibold leading-[1.35rem] text-teal-950"
                      [style.top.px]="y(paint.start)"
                      [style.height.px]="((paint.end - paint.start) / slot) * rowPx"
                    >
                      {{ time(paint.start) }}–{{ time(paint.end) }}
                    </div>
                  }
                }
              </div>
            }
          </div>
        </div>
      </div>
      @if (!readonly()) {
        <p class="mt-1.5 text-xs text-slate-500">
          Drag down a day to add {{ article() }} {{ noun() }}
          @if (preferred().length > 0 && !readonly()) {
            (or click {{ backgroundLabel().toLowerCase() }} hours to add them)
          }
          · drag {{ article() }} {{ noun() }} to move it, drag the bar at its top or bottom edge to
          resize · click to select (several at once) to edit or delete.
        </p>
      }

      <!-- Everything selected: exact times, or delete -->
      @if (selectedRows().length > 0) {
        <div class="mt-3 rounded-2xl border border-white/70 bg-white/40 p-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <p class="text-sm font-semibold text-slate-900">
              {{ selectedRows().length }}
              {{ selectedRows().length === 1 ? noun() : nouns() }} selected
            </p>
            <div class="flex gap-2">
              <button type="button" class="btn btn-quiet px-3 py-1.5" (click)="points.set([])">
                Clear selection
              </button>
              <button
                type="button"
                class="btn btn-quiet px-3 py-1.5 text-rose-800"
                (click)="removeSelected()"
              >
                Delete selected
              </button>
            </div>
          </div>
          <ng-container *ngTemplateOutlet="rowsTemplate; context: { $implicit: selectedRows() }" />
        </div>
      }
    } @else {
      <!-- Typing: the same hours on several days, and every shift as a row -->
      <div class="mt-3 rounded-2xl border border-white/70 bg-white/40 p-3">
        <p class="text-sm font-medium text-slate-700">Add the same hours on several days</p>
        <div class="mt-2 flex flex-wrap gap-1" role="group" aria-label="Days">
          @for (day of cols(); track day) {
            <button
              type="button"
              class="btn px-3 py-1.5"
              [class.badge-solid]="picked().includes(day)"
              [class.btn-quiet]="!picked().includes(day)"
              [attr.aria-pressed]="picked().includes(day)"
              (click)="toggleDay(day)"
            >
              {{ short(day) }}
            </button>
          }
          <button
            type="button"
            class="text-glass ml-1 text-sm font-medium text-teal-900"
            (click)="picked.set(picked().length === cols().length ? [] : cols().slice())"
          >
            {{ picked().length === cols().length ? 'None' : 'All days' }}
          </button>
        </div>
        <div class="mt-2 flex flex-wrap items-end gap-2">
          <div>
            <label for="quick-start" class="field-label">From</label>
            <select
              id="quick-start"
              class="glass-input w-32 rounded-xl px-2 py-1.5 text-sm"
              (change)="quickStart.set($any($event.target).value)"
            >
              @for (t of timeOptions(quickStart()); track t.value) {
                <option [value]="t.value" [selected]="t.value === quickStart()">
                  {{ t.label }}
                </option>
              }
            </select>
          </div>
          <div>
            <label for="quick-end" class="field-label">To</label>
            <select
              id="quick-end"
              class="glass-input w-32 rounded-xl px-2 py-1.5 text-sm"
              (change)="quickEnd.set($any($event.target).value)"
            >
              @for (t of timeOptions(quickEnd()); track t.value) {
                <option [value]="t.value" [selected]="t.value === quickEnd()">{{ t.label }}</option>
              }
            </select>
          </div>
          <button type="button" class="btn btn-quiet py-1.5" (click)="addQuick()">Add</button>
        </div>
      </div>

      <div class="mt-3 rounded-2xl border border-white/70 bg-white/40 p-3">
        <div class="flex items-center justify-between gap-2">
          <p class="text-sm font-medium text-slate-700">{{ capital(nouns()) }}</p>
          @if (blocks().length > 0) {
            <button
              type="button"
              class="text-glass text-sm font-medium text-rose-800"
              (click)="clearAll()"
            >
              Clear all
            </button>
          }
        </div>
        @if (blocks().length === 0) {
          <p class="mt-1 text-sm text-slate-500">No {{ nouns() }} yet. Add some above.</p>
        }
        <ng-container *ngTemplateOutlet="rowsTemplate; context: { $implicit: allRows() }" />
      </div>
    }
    @if (error()) {
      <p role="alert" class="mt-2 text-sm text-rose-800">{{ error() }}</p>
    }

    <!-- One editable row per shift: day, start, end, delete -->
    <ng-template #rowsTemplate let-rows>
      <ul class="mt-2 space-y-1.5">
        @for (row of rows; track row.index) {
          <!-- Phones: the day on its own line, the times below it. From sm (640px) up: one line. -->
          <li class="flex flex-wrap items-center gap-2">
            <span class="w-full text-sm font-medium text-slate-900 sm:w-24">{{
              label(row.block.day)
            }}</span>
            <label class="sr-only" [for]="'shift-start-' + row.index"
              >{{ label(row.block.day) }} start</label
            >
            <select
              [id]="'shift-start-' + row.index"
              class="glass-input min-w-0 flex-1 rounded-xl px-2 py-1.5 text-sm sm:w-32 sm:flex-none"
              (change)="edit(row.index, 'start', $any($event.target).value)"
            >
              @for (t of timeOptions(row.block.start); track t.value) {
                <option [value]="t.value" [selected]="t.value === row.block.start">
                  {{ t.label }}
                </option>
              }
            </select>
            <span class="text-slate-400" aria-hidden="true">–</span>
            <label class="sr-only" [for]="'shift-end-' + row.index"
              >{{ label(row.block.day) }} end</label
            >
            <select
              [id]="'shift-end-' + row.index"
              class="glass-input min-w-0 flex-1 rounded-xl px-2 py-1.5 text-sm sm:w-32 sm:flex-none"
              (change)="edit(row.index, 'end', $any($event.target).value)"
            >
              @for (t of timeOptions(row.block.end); track t.value) {
                <option [value]="t.value" [selected]="t.value === row.block.end">
                  {{ t.label }}
                </option>
              }
            </select>
            @if (row.clash) {
              <span class="badge bg-rose-100 text-rose-900">Overlaps a class</span>
            }
            <button
              type="button"
              class="icon-button ml-auto"
              [attr.aria-label]="'Delete ' + label(row.block.day) + ' ' + row.block.start"
              (click)="remove([row.index])"
            >
              ✕
            </button>
          </li>
        }
      </ul>
    </ng-template>
  `,
})
export class ShiftWeekEditor implements OnInit {
  /** The choices for every time field: quarter hours, labelled \"9:30 AM\". */
  protected readonly timeOptions = timeOptions;
  protected readonly duration = durationText;
  readonly blocks = model.required<TimeBlock[]>();
  /** The student's classes, drawn hatched; shifts overlapping one turn red. */
  readonly classes = input<TimeBlock[]>([]);
  /** The hours the student asked for, drawn in amber. */
  readonly preferred = input<TimeBlock[]>([]);
  /** The semester's weekly hour limit, if any. */
  readonly limit = input<number | null>(null);
  /** The days shown as columns (Monday to Friday unless told otherwise). */
  readonly days = input<Day[]>(WEEKDAYS);
  /** Headings for the columns instead of "Mon", "Tue"... (a date, say). */
  readonly dayLabels = input<Partial<Record<Day, string>>>({});
  /** The column to mark as today, when the calendar shows a real week. */
  readonly today = input<Day | null>(null);
  /** Spell out what every colour means (for admins reviewing someone's hours). */
  readonly fullLegend = input(false);
  /** The word on the marked column. */
  readonly todayLabel = input('Today');
  /** Only this day can be painted on; the other columns are there to look at. */
  readonly onlyDay = input<Day | null>(null);
  /** What a block is called: "shift", "class", "time"... */
  readonly noun = input('shift');
  /** How the blocks look: teal shifts, grey classes, or amber hours asked for. */
  readonly tone = input<'shift' | 'class' | 'preferred'>('shift');
  /** What the amber blocks underneath (the preferred input) are, for the legend. */
  readonly backgroundLabel = input('Asked for');
  readonly caption = input('Every week, all semester');
  /** Only the calendar, without the Calendar/Type tabs (the page offers its own list). */
  readonly calendarOnly = input(false);
  /** Just to look at: nothing can be painted, moved or selected. */
  readonly readonly = input(false);
  readonly showTotal = input(true);
  /** Where the chosen tab is remembered, so each editor keeps its own. */
  readonly modeKey = input('shifts.mode');

  protected readonly cols = computed(() => this.days());
  protected readonly columns = computed(
    () => `2.6rem repeat(${this.cols().length}, minmax(0, 1fr))`,
  );
  protected readonly nouns = computed(() =>
    this.noun().endsWith('s') ? this.noun() + 'es' : this.noun() + 's',
  );
  protected readonly article = computed(() => (/^[aeiou]/.test(this.noun()) ? 'an' : 'a'));
  protected readonly slot = SLOT;
  protected readonly rowPx = ROW_PX;
  protected readonly label = dayName;
  protected readonly time = clock;

  /** Which tab: paint on the calendar, or type. */
  protected readonly mode = signal<'calendar' | 'type'>('calendar');
  private modeLoaded = false;
  /**
   * What's selected, remembered as moments ("Monday at 9:00") rather than list positions: a shift
   * is selected if it contains one. That way the selection survives merging, moving and re-sorting.
   */
  protected readonly points = signal<Point[]>([]);
  protected readonly drag = signal<Drag | null>(null);
  protected readonly picked = signal<Day[]>([]);
  protected readonly quickStart = signal('09:00');
  protected readonly quickEnd = signal('12:00');
  protected readonly error = signal<string | null>(null);

  private readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');
  /** Whether the grid has been scrolled to the working hours since it appeared. */
  private scrolled = false;

  constructor() {
    // Remember the chosen tab under this editor's own key.
    effect(() => {
      const mode = this.mode();
      if (this.modeLoaded) {
        try {
          localStorage.setItem(`isandt.${this.modeKey()}`, JSON.stringify(mode));
        } catch {
          // storage blocked: just not remembered
        }
      }
    });
    effect(() => {
      const scroller = this.scroller()?.nativeElement;
      if (scroller && !this.scrolled) {
        this.scrolled = true;
        const first = Math.min(8 * 60, ...this.blocks().map((block) => minutes(block.start)));
        scroller.scrollTop = Math.max(0, this.y(first) - ROW_PX);
      } else if (!scroller) {
        this.scrolled = false;
      }
    });
  }

  ngOnInit(): void {
    try {
      const saved = JSON.parse(localStorage.getItem(`isandt.${this.modeKey()}`) ?? 'null');
      if (saved === 'calendar' || saved === 'type') {
        this.mode.set(saved);
      }
    } catch {
      // nothing saved, or storage blocked
    }
    this.modeLoaded = true;
  }

  /** The weekly total, counting a drag in progress so it changes while the block is still moving. */
  protected readonly hours = computed(() => {
    const blocks = this.shown().map((row) => row.block);
    const paint = this.painting();
    if (paint) {
      blocks.push({ day: paint.day, start: clock(paint.start), end: clock(paint.end) });
    }
    return Math.round(totalHours(mergeShifts(blocks)) * 10) / 10;
  });
  protected readonly overLimit = computed(
    () => this.limit() !== null && this.hours() > this.limit()!,
  );

  /** The hours the grid shows: 7:00–22:00, stretched to fit anything earlier or later. */
  protected readonly range = computed(() => {
    const all = [...this.blocks(), ...this.classes(), ...this.preferred()].filter((block) =>
      this.cols().includes(block.day),
    );
    const first = Math.min(7 * 60, ...all.map((block) => minutes(block.start)));
    const last = Math.max(22 * 60, ...all.map((block) => minutes(block.end)));
    return { start: Math.floor(first / 60) * 60, end: Math.ceil(last / 60) * 60 };
  });
  protected readonly height = computed(
    () => ((this.range().end - this.range().start) / SLOT) * ROW_PX,
  );
  protected readonly hourMarks = computed(() => {
    const marks: number[] = [];
    for (let at = this.range().start; at < this.range().end; at += 60) {
      marks.push(at);
    }
    return marks;
  });

  /** Every shift as a row: its position in the list, whether it overlaps a class, whether it's selected. */
  protected readonly allRows = computed(() =>
    this.blocks().map((block, index) => ({
      block,
      index,
      clash: this.classes().some((lesson) => overlaps(lesson, block)),
      selected: this.points().some((point) => contains(block, point)),
    })),
  );

  protected readonly selectedRows = computed(() => this.allRows().filter((row) => row.selected));

  /** The shifts to draw, with the one being dragged shown where it's going. */
  protected readonly shown = computed(() => {
    const drag = this.drag();
    return this.allRows().map((row) => {
      if (!drag || drag.mode === 'paint' || drag.index !== row.index) {
        return row;
      }
      const block = { ...row.block, start: clock(drag.start), end: clock(drag.end) };
      return { ...row, block, clash: this.classes().some((lesson) => overlaps(lesson, block)) };
    });
  });

  /** The shift being painted, while dragging on an empty spot. */
  protected readonly painting = computed(() => {
    const drag = this.drag();
    if (drag?.mode !== 'paint') {
      return null;
    }
    return {
      day: drag.day,
      start: Math.min(drag.anchor, drag.current),
      end: Math.max(drag.anchor, drag.current) + SLOT,
    };
  });

  // ---- Drawing helpers ----

  /** Pixels from the top of the grid for a time ("09:30" or minutes). */
  protected y(time: string | number): number {
    return (
      (((typeof time === 'string' ? minutes(time) : time) - this.range().start) / SLOT) * ROW_PX
    );
  }

  protected span(block: TimeBlock): number {
    return ((minutes(block.end) - minutes(block.start)) / SLOT) * ROW_PX;
  }

  protected on(blocks: TimeBlock[], day: Day): TimeBlock[] {
    return blocks.filter((block) => block.day === day);
  }

  protected capital(text: string): string {
    return text.charAt(0).toUpperCase() + text.slice(1);
  }

  protected short(day: Day): string {
    return dayName(day).slice(0, 3);
  }

  /** 13 * 60 → "1 PM" */
  protected hourLabel(at: number): string {
    const hour = at / 60;
    return `${hour % 12 || 12} ${hour < 12 ? 'AM' : 'PM'}`;
  }

  // ---- Painting, moving and resizing ----

  /** Pressing on an empty spot starts painting a new shift. */
  protected paintStart(event: PointerEvent, day: Day, column: HTMLElement): void {
    if (
      event.button !== 0 ||
      (event.target as Element).closest('[data-shift]') ||
      (this.onlyDay() && this.onlyDay() !== day)
    ) {
      return;
    }
    const at = this.slotAt(event, column);
    column.setPointerCapture(event.pointerId);
    this.drag.set({ mode: 'paint', day, anchor: at, current: at });
    event.preventDefault();
  }

  /** Pressing on a shift (or one of its edges) starts moving (or resizing) it. */
  protected grab(
    event: PointerEvent,
    index: number,
    mode: 'move' | 'top' | 'bottom',
    column: HTMLElement,
  ): void {
    if (event.button !== 0) {
      return;
    }
    event.stopPropagation();
    const block = this.blocks()[index];
    column.setPointerCapture(event.pointerId);
    this.drag.set({
      mode,
      index,
      originY: event.clientY,
      moved: false,
      from: minutes(block.start),
      to: minutes(block.end),
      start: minutes(block.start),
      end: minutes(block.end),
    });
  }

  protected pointerMove(event: PointerEvent, column: HTMLElement): void {
    const drag = this.drag();
    if (!drag) {
      return;
    }
    if (drag.mode === 'paint') {
      this.drag.set({ ...drag, current: this.slotAt(event, column) });
      return;
    }
    const delta = Math.round((event.clientY - drag.originY) / ROW_PX) * SLOT;
    const { start: top, end: bottom } = this.range();
    let start = drag.from;
    let end = drag.to;
    if (drag.mode === 'move') {
      start = clamp(drag.from + delta, top, bottom - (drag.to - drag.from));
      end = start + (drag.to - drag.from);
    } else if (drag.mode === 'top') {
      start = clamp(drag.from + delta, top, drag.to - SLOT);
    } else {
      end = clamp(drag.to + delta, drag.from + SLOT, bottom);
    }
    this.drag.set({ ...drag, start, end, moved: drag.moved || delta !== 0 });
  }

  protected pointerUp(): void {
    const drag = this.drag();
    this.drag.set(null);
    if (!drag) {
      return;
    }
    if (drag.mode === 'paint') {
      // A click without dragging: clear the selection if there is one, otherwise add a one-hour shift.
      if (drag.anchor === drag.current && this.points().length > 0) {
        this.points.set([]);
        return;
      }
      // A click on an amber "asked for" block: add exactly those hours, ready to resize.
      const asked =
        drag.anchor === drag.current
          ? this.preferred().find(
              (b) =>
                b.day === drag.day &&
                minutes(b.start) <= drag.anchor &&
                drag.anchor < minutes(b.end),
            )
          : undefined;
      if (asked) {
        this.commit([...this.blocks(), { day: asked.day, start: asked.start, end: asked.end }]);
        this.points.update((points) => [...points, { day: asked.day, at: minutes(asked.start) }]);
        return;
      }
      const start = Math.min(drag.anchor, drag.current);
      const end =
        drag.anchor === drag.current
          ? Math.min(start + 60, this.range().end)
          : Math.max(drag.anchor, drag.current) + SLOT;
      this.commit([...this.blocks(), { day: drag.day, start: clock(start), end: clock(end) }]);
      this.points.update((points) => [...points, { day: drag.day, at: start }]);
    } else if (drag.moved) {
      const block = this.blocks()[drag.index];
      this.commit(
        this.blocks().map((b, i) =>
          i === drag.index ? { ...b, start: clock(drag.start), end: clock(drag.end) } : b,
        ),
      );
      this.repoint(block, { day: block.day, at: drag.start });
    }
  }

  // ---- Selecting and editing ----

  /** Clicking a shift adds it to the selection, or takes it out again. */
  protected toggle(index: number): void {
    const block = this.blocks()[index];
    if (this.points().some((point) => contains(block, point))) {
      this.points.update((points) => points.filter((point) => !contains(block, point)));
    } else {
      this.points.update((points) => [...points, { day: block.day, at: minutes(block.start) }]);
    }
  }

  protected edit(index: number, field: 'start' | 'end', value: string): void {
    const block = this.blocks()[index];
    if (!block || !value) {
      return;
    }
    const edited = { ...block, [field]: value };
    if (minutes(edited.end) <= minutes(edited.start)) {
      this.error.set(`${this.capital(this.article())} ${this.noun()} has to end after it starts.`);
      return;
    }
    this.commit(this.blocks().map((b, i) => (i === index ? edited : b)));
    this.repoint(block, { day: edited.day, at: minutes(edited.start) });
  }

  protected remove(indexes: number[]): void {
    const removed = indexes.map((index) => this.blocks()[index]);
    this.blocks.set(this.blocks().filter((_, i) => !indexes.includes(i)));
    this.points.update((points) =>
      points.filter((point) => !removed.some((block) => block && contains(block, point))),
    );
  }

  protected removeSelected(): void {
    this.remove(this.selectedRows().map((row) => row.index));
  }

  protected clearAll(): void {
    this.blocks.set([]);
    this.points.set([]);
  }

  protected toggleDay(day: Day): void {
    this.picked.update((days) =>
      days.includes(day) ? days.filter((d) => d !== day) : [...days, day],
    );
  }

  protected addQuick(): void {
    if (this.picked().length === 0) {
      this.error.set('Pick at least one day.');
      return;
    }
    if (
      !this.quickStart() ||
      !this.quickEnd() ||
      minutes(this.quickEnd()) <= minutes(this.quickStart())
    ) {
      this.error.set(`${this.capital(this.article())} ${this.noun()} has to end after it starts.`);
      return;
    }
    this.error.set(null);
    this.blocks.set(addOnDays(this.blocks(), this.picked(), this.quickStart(), this.quickEnd()));
  }

  /** Saves a change, tidied by mergeShifts. */
  private commit(next: TimeBlock[]): void {
    this.blocks.set(mergeShifts(next));
    this.error.set(null);
  }

  /** A selected shift moved or changed: its selection follows it. */
  private repoint(before: TimeBlock, after: Point): void {
    if (this.points().some((point) => contains(before, point))) {
      this.points.update((points) => [
        ...points.filter((point) => !contains(before, point)),
        after,
      ]);
    }
  }

  /** The half-hour row under the pointer, as minutes after midnight. */
  private slotAt(event: PointerEvent, column: HTMLElement): number {
    const rows = (this.range().end - this.range().start) / SLOT;
    const row = clamp(
      Math.floor((event.clientY - column.getBoundingClientRect().top) / ROW_PX),
      0,
      rows - 1,
    );
    return this.range().start + row * SLOT;
  }
}

/** A moment in the week: a day and minutes after midnight. */
interface Point {
  day: Day;
  at: number;
}

function contains(block: TimeBlock, point: Point): boolean {
  return (
    block.day === point.day && minutes(block.start) <= point.at && point.at < minutes(block.end)
  );
}

function clamp(value: number, low: number, high: number): number {
  return Math.min(Math.max(value, low), high);
}
