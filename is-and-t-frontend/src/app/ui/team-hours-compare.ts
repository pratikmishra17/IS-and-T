import { Component, OnInit, computed, inject, input, model, signal } from '@angular/core';
import { errorMessage } from '../services/errors';
import {
  ALL_DAYS,
  AdminScheduleApi,
  Day,
  StudentSchedule,
  TimeBlock,
  WEEKDAYS,
  dayName,
  minutes,
  totalHours,
} from '../services/schedule';

/** One row of the comparison: a student's weekly shifts and classes. */
interface Row {
  id: number;
  name: string;
  shifts: TimeBlock[];
  classes: TimeBlock[];
  current: boolean;
}

/**
 * For an admin setting one student's shifts: everyone's weekly shifts and classes side by side,
 * one row per student and a small timeline per day. Off until the admin asks for it, and only
 * then are the other students' schedules loaded. The student being edited is the first row and
 * follows the shifts as they're changed.
 */
@Component({
  selector: 'app-team-hours-compare',
  template: `
    <div class="rounded-2xl border border-white/70 bg-white/40 p-3">
      <label class="flex cursor-pointer items-center gap-2 text-sm font-medium text-slate-900">
        <input
          type="checkbox"
          class="size-4 accent-teal-800"
          [checked]="on()"
          (change)="toggle($any($event.target).checked)"
        />
        Show other students’ hours and classes
      </label>

      @if (on()) {
        @if (loading()) {
          <p class="mt-3 text-sm text-slate-500">Loading everyone’s hours…</p>
        }
        @if (error()) {
          <p role="alert" class="mt-3 text-sm text-rose-800">{{ error() }}</p>
        }

        @if (!loading() && others().length === 0 && !error()) {
          <p class="mt-3 text-sm text-slate-500">There are no other students to compare with.</p>
        }
        @if (others().length > 0) {
          <div
            class="mt-3 flex flex-wrap items-center gap-1.5"
            role="group"
            aria-label="Students to show"
          >
            <button
              type="button"
              class="text-xs font-medium text-teal-900 hover:underline"
              (click)="showAll()"
            >
              All
            </button>
            <button
              type="button"
              class="mr-1 text-xs font-medium text-teal-900 hover:underline"
              (click)="hidden.set(allIds())"
            >
              None
            </button>
            @for (student of others(); track student.id) {
              <button
                type="button"
                class="badge border px-2.5 py-1"
                [attr.aria-pressed]="!hidden().includes(student.id)"
                [class]="
                  hidden().includes(student.id)
                    ? 'border-slate-300 bg-white/40 text-slate-500'
                    : 'border-teal-600 bg-teal-100 text-teal-950'
                "
                (click)="flip(student.id)"
              >
                {{ student.name }}
              </button>
            }
          </div>

          <p class="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-600">
            <span class="flex items-center gap-1.5"
              ><span class="shift-block inline-block h-3 w-6 rounded"></span> Shift</span
            >
            <span class="flex items-center gap-1.5"
              ><span class="shift-class inline-block h-3 w-6 rounded"></span> Class (can’t
              work)</span
            >
            <span
              >Each day runs {{ hourText(range().start) }} to {{ hourText(range().end) }}. Point at
              a block to see its times.</span
            >
          </p>

          <div class="mt-2 overflow-x-auto">
            <div class="min-w-[38rem]">
              <div class="grid gap-1" [style.grid-template-columns]="columns()">
                <div></div>
                @for (day of days(); track day) {
                  <div
                    class="text-center text-xs font-semibold uppercase tracking-wider text-slate-500"
                  >
                    {{ short(day) }}
                  </div>
                }
              </div>
              @for (row of rows(); track row.id) {
                <div
                  class="row-compare mt-1 grid items-center gap-1"
                  [style.grid-template-columns]="columns()"
                  [attr.data-student]="row.id"
                >
                  <div class="min-w-0 pr-1">
                    <p class="truncate text-xs font-semibold text-slate-900" [title]="row.name">
                      {{ row.name }}
                    </p>
                    <p class="text-[0.68rem] text-slate-500">
                      {{ row.current ? 'Reviewing · ' : '' }}{{ hours(row.shifts) }} h
                    </p>
                  </div>
                  @for (day of days(); track day) {
                    <div
                      class="relative h-9 overflow-hidden rounded-md bg-white/40"
                      [class.ring-1]="row.current"
                      [class.ring-teal-500]="row.current"
                    >
                      @for (block of on_(row.classes, day); track $index) {
                        <span
                          class="shift-class absolute inset-y-0"
                          [style.left.%]="x(block.start)"
                          [style.width.%]="x(block.end) - x(block.start)"
                          [title]="row.name + ': class ' + block.start + '–' + block.end"
                        ></span>
                      }
                      @for (block of on_(row.shifts, day); track $index) {
                        <span
                          class="shift-block absolute inset-y-1.5 rounded"
                          [style.left.%]="x(block.start)"
                          [style.width.%]="x(block.end) - x(block.start)"
                          [title]="row.name + ': shift ' + block.start + '–' + block.end"
                        ></span>
                      }
                    </div>
                  }
                </div>
              }
            </div>
          </div>
        }
      }
    </div>
  `,
})
export class TeamHoursCompare implements OnInit {
  private readonly api = inject(AdminScheduleApi);

  /** Whether the comparison is showing; kept by the parent, so reloading the panel leaves it open. */
  readonly on = model(false);
  readonly semesterId = input.required<number>();
  readonly studentId = input.required<number>();
  readonly studentName = input.required<string>();
  /** The shifts being edited right now, not yet saved. */
  readonly shifts = input.required<TimeBlock[]>();
  readonly classes = input.required<TimeBlock[]>();

  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly others = signal<Row[]>([]);
  /** The students switched off; everyone shows until then. */
  protected readonly hidden = signal<number[]>([]);
  private loaded = false;

  protected readonly allIds = computed(() => this.others().map((student) => student.id));
  protected readonly rows = computed<Row[]>(() => [
    {
      id: this.studentId(),
      name: this.studentName(),
      shifts: this.shifts(),
      classes: this.classes(),
      current: true,
    },
    ...this.others().filter((student) => !this.hidden().includes(student.id)),
  ]);
  /** Monday to Friday, plus a weekend day someone has something on. */
  protected readonly days = computed<Day[]>(() => {
    const used = this.rows()
      .flatMap((row) => [...row.shifts, ...row.classes])
      .map((block) => block.day);
    return ALL_DAYS.filter((day) => WEEKDAYS.includes(day) || used.includes(day));
  });
  protected readonly columns = computed(() => `8rem repeat(${this.days().length}, minmax(0, 1fr))`);
  /** 7 AM to 10 PM, stretched to fit anything earlier or later. */
  protected readonly range = computed(() => {
    const all = this.rows().flatMap((row) => [...row.shifts, ...row.classes]);
    const first = Math.min(7 * 60, ...all.map((block) => minutes(block.start)));
    const last = Math.max(22 * 60, ...all.map((block) => minutes(block.end)));
    return { start: Math.floor(first / 60) * 60, end: Math.ceil(last / 60) * 60 };
  });

  ngOnInit(): void {
    if (this.on()) {
      void this.load();
    }
  }

  protected toggle(on: boolean): void {
    this.on.set(on);
    if (on && !this.loaded) {
      void this.load();
    }
  }

  protected showAll(): void {
    this.hidden.set([]);
  }

  protected flip(id: number): void {
    this.hidden.update((ids) =>
      ids.includes(id) ? ids.filter((other) => other !== id) : [...ids, id],
    );
  }

  protected on_(blocks: TimeBlock[], day: Day): TimeBlock[] {
    return blocks.filter((block) => block.day === day);
  }

  protected x(time: string): number {
    const { start, end } = this.range();
    return ((minutes(time) - start) / (end - start)) * 100;
  }

  protected hours(blocks: TimeBlock[]): number {
    return Math.round(totalHours(blocks) * 10) / 10;
  }

  protected short(day: Day): string {
    return dayName(day).slice(0, 3);
  }

  /** 13 * 60 → "1 PM" */
  protected hourText(at: number): string {
    const hour = at / 60;
    return `${hour % 12 || 12} ${hour < 12 ? 'AM' : 'PM'}`;
  }

  private async load(): Promise<void> {
    this.loading.set(true);
    this.error.set(null);
    try {
      const week = await this.api.week();
      const students = week.students.filter((student) => student.studentId !== this.studentId());
      const results = await Promise.allSettled(
        students.map((student) => this.api.student(student.studentId, this.semesterId())),
      );
      const schedules = results.flatMap((result) =>
        result.status === 'fulfilled' ? [result.value] : [],
      );
      this.others.set(
        schedules.map((schedule: StudentSchedule) => ({
          id: schedule.studentId,
          name: schedule.studentName,
          shifts: schedule.shifts,
          classes: schedule.classes,
          current: false,
        })),
      );
      this.loaded = true;
      if (schedules.length < students.length) {
        this.error.set(`${students.length - schedules.length} student’s hours couldn’t be loaded.`);
      }
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.loading.set(false);
    }
  }
}
