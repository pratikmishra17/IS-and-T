import { Component, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { errorMessage } from '../services/errors';
import { MyWeek, PortalApi } from '../services/portal';
import {
  ALL_DAYS,
  Day,
  TimeBlock,
  WEEKDAYS,
  minutes,
  timeOptions,
  totalHours,
} from '../services/schedule';
import { remembered } from '../services/remember';
import { ShiftWeekEditor } from './shift-week-editor';
import { Hours, TeamApi } from '../services/team';
import { MyTimeOffApi } from '../services/time-off';
import { SidePanel } from './side-panel';
import { Toasts } from './toast';

/** What the student is asking for: time off, different hours that day, or different hours every week. */
export type ChangeKind = 'off' | 'day' | 'week';

interface Draft {
  date: string;
  kind: ChangeKind;
  /** Time off: the whole day, one of that day's shifts, or some hours. */
  offKind: 'day' | 'shift' | 'hours';
  shift: string;
  offStart: string;
  offEnd: string;
  /** Different hours: the hours they'd work that day (none = not working). */
  hours: Hours[];
  note: string;
  /** What that day has now. */
  current: Hours[];
  /** The whole week that day falls in, to show around the request and to add up its hours. */
  week: MyWeek | null;
  /** The hours were typed or picked by hand, so changing the date leaves them alone. */
  hoursEdited: boolean;
}

/**
 * "Ask for a change": the one form a student uses to change when they work, from the Schedule page
 * or the Team page. Time off becomes a time-off request; different hours become a shift change
 * (that day only, or every week from then on). Both go to the admins' Student requests list, and
 * both show in the student's My requests. open(date) shows it; (sent) fires after a request is sent.
 */
@Component({
  selector: 'app-change-request',
  imports: [FormsModule, SidePanel, ShiftWeekEditor],
  template: `
    <app-side-panel
      [open]="!!draft()"
      [wide]="true"
      title="Ask for a change"
      (closed)="draft.set(null)"
    >
      @if (draft(); as d) {
        <form
          class="space-y-4 text-sm"
          (ngSubmit)="send()"
          (input)="error.set(null)"
          (change)="error.set(null)"
        >
          <div>
            <label class="block font-medium text-slate-900" for="change-date">Day</label>
            <input
              id="change-date"
              type="date"
              class="glass-input mt-1 rounded-xl px-3 py-2"
              [min]="today"
              [ngModel]="d.date"
              name="date"
              (ngModelChange)="dateChanged($event)"
            />
            <p class="mt-1 text-xs text-slate-500">
              {{
                loadingDay()
                  ? 'Checking that day…'
                  : d.current.length
                    ? 'You work ' + hoursText(d.current) + ' that day now.'
                    : 'You’re not working that day now.'
              }}
            </p>
          </div>

          @if (d.kind === 'off' || hoursView() === 'list') {
            <app-shift-week-editor
              [blocks]="weekBlocks(d)"
              [days]="weekDays(d)"
              [dayLabels]="weekLabels(d)"
              [today]="dayOf(d.date)"
              todayLabel="Selected"
              [caption]="d.kind === 'off' ? 'Your week' : 'Your week with this change'"
              [readonly]="true"
              [showTotal]="false"
            />
          }

          <fieldset>
            <legend class="font-medium text-slate-900">What do you need?</legend>
            <div class="mt-1.5 space-y-1.5">
              @for (option of kinds(d); track option.id) {
                <label
                  class="flex cursor-pointer items-start gap-2 rounded-xl border px-3 py-2"
                  [class]="
                    d.kind === option.id
                      ? 'border-teal-700 bg-teal-50/80'
                      : 'border-white/80 bg-white/40'
                  "
                  [class.opacity-50]="option.disabled"
                >
                  <input
                    type="radio"
                    name="kind"
                    class="mt-0.5"
                    [attr.data-option]="option.id"
                    [value]="option.id"
                    [disabled]="option.disabled"
                    [(ngModel)]="d.kind"
                  />
                  <span
                    ><span class="block font-medium text-slate-900">{{ option.label }}</span
                    ><span class="block text-xs text-slate-600">{{ option.help }}</span></span
                  >
                </label>
              }
            </div>
          </fieldset>

          @if (d.kind === 'off') {
            <fieldset>
              <legend class="font-medium text-slate-900">How much?</legend>
              <div class="mt-1.5 grid grid-cols-3 gap-2">
                @for (option of offKinds; track option.id) {
                  <label
                    class="flex cursor-pointer items-center justify-center rounded-xl border px-2 py-2 text-center font-medium"
                    [class]="
                      d.offKind === option.id
                        ? 'border-teal-700 bg-teal-50 text-teal-950'
                        : 'border-white/80 bg-white/50 text-slate-700'
                    "
                  >
                    <input
                      type="radio"
                      name="off-kind"
                      class="sr-only"
                      [attr.data-option]="option.id"
                      [value]="option.id"
                      [(ngModel)]="d.offKind"
                    />{{ option.label }}
                  </label>
                }
              </div>
            </fieldset>
            @if (d.offKind === 'shift') {
              <div>
                <label for="off-shift" class="block font-medium text-slate-900">Which shift</label>
                @if (d.current.length === 0) {
                  <p id="off-shift" class="mt-1 text-slate-500">You have no shifts that day.</p>
                } @else {
                  <select
                    id="off-shift"
                    class="glass-input mt-1 w-full rounded-xl px-3 py-2"
                    [(ngModel)]="d.shift"
                    name="shift"
                  >
                    @for (shift of d.current; track shift.start) {
                      <option [value]="shift.start + '-' + shift.end">
                        {{ shift.start }}–{{ shift.end }}
                      </option>
                    }
                  </select>
                }
              </div>
            }
            @if (d.offKind === 'hours') {
              <div class="grid grid-cols-2 gap-2 sm:w-72">
                <div>
                  <label for="off-start" class="block font-medium text-slate-900">From</label
                  ><select
                    id="off-start"
                    class="glass-input mt-1 w-full rounded-xl px-3 py-2"
                    [(ngModel)]="d.offStart"
                    name="offStart"
                  >
                    @for (t of timeOptions(d.offStart); track t.value) {
                      <option [value]="t.value">{{ t.label }}</option>
                    }
                  </select>
                </div>
                <div>
                  <label for="off-end" class="block font-medium text-slate-900">To</label
                  ><select
                    id="off-end"
                    class="glass-input mt-1 w-full rounded-xl px-3 py-2"
                    [(ngModel)]="d.offEnd"
                    name="offEnd"
                  >
                    @for (t of timeOptions(d.offEnd); track t.value) {
                      <option [value]="t.value">{{ t.label }}</option>
                    }
                  </select>
                </div>
              </div>
            }
          } @else {
            <div>
              <div class="flex flex-wrap items-center justify-between gap-2">
                <p class="font-medium text-slate-900">
                  Hours you’d work {{ d.kind === 'week' ? 'every ' + weekday(d.date) : 'that day' }}
                </p>
                <div
                  role="tablist"
                  aria-label="How to enter the hours"
                  class="inline-flex gap-1 rounded-xl border border-white/60 bg-white/30 p-0.5 text-xs"
                >
                  <button
                    type="button"
                    role="tab"
                    class="rounded-lg px-3 py-1 font-medium"
                    [class.nav-item-active]="hoursView() === 'list'"
                    [class.text-slate-700]="hoursView() !== 'list'"
                    [attr.aria-selected]="hoursView() === 'list'"
                    (click)="hoursView.set('list')"
                  >
                    List
                  </button>
                  <button
                    type="button"
                    role="tab"
                    class="rounded-lg px-3 py-1 font-medium"
                    [class.nav-item-active]="hoursView() === 'calendar'"
                    [class.text-slate-700]="hoursView() !== 'calendar'"
                    [attr.aria-selected]="hoursView() === 'calendar'"
                    (click)="hoursView.set('calendar')"
                  >
                    Calendar
                  </button>
                </div>
              </div>
              @if (hoursView() === 'calendar') {
                <div class="mt-2">
                  <app-shift-week-editor
                    [blocks]="asBlocks(d)"
                    (blocksChange)="setHours($event)"
                    [days]="weekDays(d)"
                    [dayLabels]="weekLabels(d)"
                    [onlyDay]="dayOf(d.date)"
                    [today]="dayOf(d.date)"
                    todayLabel="Selected"
                    [preferred]="nowBlocks(d)"
                    backgroundLabel="Your week now"
                    noun="time"
                    [caption]="d.kind === 'week' ? 'Every ' + weekday(d.date) : 'That day only'"
                    [calendarOnly]="true"
                    [showTotal]="false"
                  />
                </div>
              } @else {
                @for (h of d.hours; track $index; let i = $index) {
                  <div class="mt-1.5 flex items-center gap-2">
                    <select
                      class="glass-input rounded-xl px-2 py-1.5"
                      [attr.aria-label]="'Start ' + (i + 1)"
                      [(ngModel)]="h.start"
                      (ngModelChange)="d.hoursEdited = true"
                      [name]="'start' + i"
                    >
                      @for (t of timeOptions(h.start); track t.value) {
                        <option [value]="t.value">{{ t.label }}</option>
                      }
                    </select>
                    <span aria-hidden="true">–</span>
                    <select
                      class="glass-input rounded-xl px-2 py-1.5"
                      [attr.aria-label]="'End ' + (i + 1)"
                      [(ngModel)]="h.end"
                      (ngModelChange)="d.hoursEdited = true"
                      [name]="'end' + i"
                    >
                      @for (t of timeOptions(h.end); track t.value) {
                        <option [value]="t.value">{{ t.label }}</option>
                      }
                    </select>
                    <button
                      type="button"
                      class="icon-button"
                      [attr.aria-label]="'Remove time ' + (i + 1)"
                      (click)="removeHours(i)"
                    >
                      ✕
                    </button>
                  </div>
                }
                @if (d.hours.length === 0) {
                  <p class="mt-1.5 text-slate-600">Not working that day.</p>
                }
                <button
                  type="button"
                  class="btn btn-quiet mt-2 px-2.5 py-1 text-xs"
                  (click)="addHours()"
                >
                  + Add a time
                </button>
              }
              @if (d.week) {
                <p
                  class="mt-2"
                  role="status"
                  [class.font-semibold]="overLimit(d)"
                  [class.over-limit]="overLimit(d)"
                  [class.text-slate-700]="!overLimit(d)"
                >
                  This makes your week {{ weekHours(d) }} h
                  @if (d.week.weeklyHourLimit; as limit) {
                    of {{ limit }} h
                  }
                  .
                  @if (overLimit(d)) {
                    That’s {{ hoursOver(d) }} h over the limit.
                  }
                </p>
              }
            </div>
          }

          <div>
            <label class="block font-medium text-slate-900" for="change-note">Why (optional)</label>
            <textarea
              id="change-note"
              rows="2"
              maxlength="500"
              class="glass-input mt-1 w-full rounded-xl px-3 py-2"
              [(ngModel)]="d.note"
              name="note"
              placeholder="Exam, doctor’s appointment…"
            ></textarea>
          </div>
          <!-- Only time off is answered by email. A different-hours request has no email, so the answer is only on My requests. -->
          <p class="text-xs text-slate-500">
            {{
              d.kind === 'off'
                ? 'An admin approves or declines it, and you get an email.'
                : 'An admin approves or declines it, and you’ll see the answer under My requests. There’s no email for this one.'
            }}
            If you won’t be working when you have a task, it goes to someone else who is.
          </p>
          @if (error()) {
            <p class="rounded-2xl bg-rose-50/90 px-4 py-3 text-rose-900" role="alert">
              {{ error() }}
            </p>
          }
          <button
            type="submit"
            class="btn submit-button text-white"
            [disabled]="busy() || loadingDay()"
          >
            {{ busy() ? 'Sending…' : 'Send to the admins' }}
          </button>
        </form>
      }
    </app-side-panel>
  `,
})
export class ChangeRequestPanel {
  /** The choices for every time field: quarter hours, labelled \"9:30 AM\". */
  protected readonly timeOptions = timeOptions;
  private readonly portal = inject(PortalApi);
  private readonly team = inject(TeamApi);
  private readonly timeOff = inject(MyTimeOffApi);
  private readonly toasts = inject(Toasts);

  readonly sent = output<void>();

  protected readonly today = new Date().toLocaleDateString('en-CA');
  protected readonly draft = signal<Draft | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly loadingDay = signal(false);
  /** Different hours: painted on a calendar column, or typed as rows. */
  protected readonly hoursView = remembered<'calendar' | 'list'>('change.hoursView', 'list', {
    allowed: ['calendar', 'list'],
  });
  protected readonly offKinds = [
    { id: 'day', label: 'Whole day' },
    { id: 'shift', label: 'One shift' },
    { id: 'hours', label: 'Some hours' },
  ] as const;

  /**
   * Opens the form on a date. With picked hours (dragged across your own row on the Team page), it
   * starts as "different hours that day": what you work now plus the time picked.
   */
  async open(date: string, picked?: Hours, kind: ChangeKind = 'off'): Promise<void> {
    this.error.set(null);
    this.draft.set({
      date,
      kind: picked ? 'day' : kind,
      offKind: 'day',
      shift: '',
      offStart: '09:00',
      offEnd: '12:00',
      hours: [],
      note: '',
      current: [],
      week: null,
      hoursEdited: !!picked,
    });
    await this.loadDay(date, picked);
  }

  protected async dateChanged(date: string): Promise<void> {
    this.draft.update(
      (d) => d && { ...d, date, kind: d.kind === 'week' && isWeekend(date) ? 'day' : d.kind },
    );
    await this.loadDay(date);
  }

  protected kinds(d: Draft): { id: ChangeKind; label: string; help: string; disabled: boolean }[] {
    return [
      {
        id: 'off',
        label: 'Time off',
        help: 'Not working some or all of that day.',
        disabled: false,
      },
      {
        id: 'day',
        label: 'Different hours that day',
        help: `Only on ${this.dateText(d.date)}.`,
        disabled: false,
      },
      {
        id: 'week',
        label: `Different hours every ${this.weekday(d.date)}`,
        help: isWeekend(d.date)
          ? 'Weekly shifts are Monday to Friday.'
          : `From ${this.dateText(d.date)} on. Earlier weeks stay as they were.`,
        disabled: isWeekend(d.date),
      },
    ];
  }

  protected dayOf(date: string): Day {
    return ALL_DAYS[(new Date(`${date}T12:00:00`).getDay() + 6) % 7];
  }

  /** The hours asked for, as blocks on that day's calendar column. */
  protected asBlocks(d: Draft): TimeBlock[] {
    return d.hours.map((h) => ({ day: this.dayOf(d.date), start: h.start, end: h.end }));
  }

  /** What the week has now, drawn underneath. */
  protected nowBlocks(d: Draft): TimeBlock[] {
    return [
      ...this.otherDays(d),
      ...d.current.map((h) => ({ day: this.dayOf(d.date), start: h.start, end: h.end })),
    ];
  }

  /** The week as it would be: the chosen day's new hours (unless it's time off) and every other day as it is. */
  protected weekBlocks(d: Draft): TimeBlock[] {
    const chosen = d.kind === 'off' ? d.current : d.hours;
    return [
      ...this.otherDays(d),
      ...chosen.map((h) => ({ day: this.dayOf(d.date), start: h.start, end: h.end })),
    ];
  }

  /** Monday to Friday, plus a weekend day that is chosen or has shifts. */
  protected weekDays(d: Draft): Day[] {
    const used = this.weekBlocks(d).map((block) => block.day);
    return ALL_DAYS.filter(
      (day) => WEEKDAYS.includes(day) || day === this.dayOf(d.date) || used.includes(day),
    );
  }

  protected weekLabels(d: Draft): Partial<Record<Day, string>> {
    const labels: Partial<Record<Day, string>> = {};
    d.week?.days.forEach((day) => {
      labels[this.dayOf(day.date)] = new Date(`${day.date}T12:00:00`).toLocaleDateString('en-US', {
        weekday: 'short',
        day: 'numeric',
      });
    });
    return labels;
  }

  protected weekHours(d: Draft): number {
    return Math.round(totalHours(this.weekBlocks(d)) * 100) / 100;
  }

  protected overLimit(d: Draft): boolean {
    const limit = d.week?.weeklyHourLimit;
    return !!limit && this.weekHours(d) > limit;
  }

  protected hoursOver(d: Draft): number {
    return Math.round((this.weekHours(d) - (d.week?.weeklyHourLimit ?? 0)) * 100) / 100;
  }

  /** The shifts on every day but the chosen one. */
  private otherDays(d: Draft): TimeBlock[] {
    return (d.week?.days ?? [])
      .filter((day) => day.date !== d.date)
      .flatMap((day) =>
        day.shifts.map((s) => ({ day: this.dayOf(day.date), start: s.start, end: s.end })),
      );
  }

  protected setHours(blocks: TimeBlock[]): void {
    this.draft.update(
      (d) =>
        d && {
          ...d,
          hoursEdited: true,
          hours: blocks
            .filter((b) => b.day === this.dayOf(d.date))
            .map((b) => ({ start: b.start, end: b.end })),
        },
    );
  }

  protected addHours(): void {
    this.draft.update(
      (d) =>
        d && { ...d, hoursEdited: true, hours: [...d.hours, { start: '13:00', end: '15:00' }] },
    );
  }

  protected removeHours(index: number): void {
    this.draft.update(
      (d) => d && { ...d, hoursEdited: true, hours: d.hours.filter((_, i) => i !== index) },
    );
  }

  protected weekday(date: string): string {
    return new Date(`${date}T12:00:00`).toLocaleDateString('en-US', { weekday: 'long' });
  }

  protected hoursText(hours: Hours[]): string {
    return hours.map((h) => `${h.start}–${h.end}`).join(', ');
  }

  protected async send(): Promise<void> {
    const d = this.draft();
    if (!d) {
      return;
    }
    if (!d.date) {
      this.error.set('Choose a day first.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      if (d.kind === 'off') {
        let start: string | null = null;
        let end: string | null = null;
        if (d.offKind === 'shift') {
          [start, end] = d.shift ? d.shift.split('-') : [null, null];
        } else if (d.offKind === 'hours') {
          [start, end] = [d.offStart, d.offEnd];
        }
        if (d.offKind !== 'day' && (!start || !end)) {
          throw new Error('Choose the shift or the hours you need off.');
        }
        await this.timeOff.request(d.date, start, end, d.note);
      } else {
        if (d.hours.some((h) => !h.start || !h.end || minutes(h.end) <= minutes(h.start))) {
          throw new Error('Each time needs an end after its start.');
        }
        await this.team.requestChange({
          scope: d.kind === 'week' ? 'EVERY_WEEK' : 'ONE_DAY',
          date: d.date,
          hours: d.hours,
          note: d.note,
        });
      }
      this.toasts.success('Sent. You’ll see the answer under My requests.');
      this.draft.set(null);
      this.sent.emit();
    } catch (error) {
      this.error.set(
        error instanceof Error && !('status' in error) ? error.message : errorMessage(error),
      );
    } finally {
      this.busy.set(false);
    }
  }

  /**
   * Fetches what the student works on that date. Unless they've typed their own hours, the hours
   * start as that day's (so switching from Monday to Thursday shows Thursday's, not Monday's).
   */
  private async loadDay(date: string, picked?: Hours): Promise<void> {
    if (!date) {
      return;
    }
    this.loadingDay.set(true);
    try {
      const week = await this.portal.week(date);
      const current = (week.days.find((day) => day.date === date)?.shifts ?? []).map((s) => ({
        start: s.start,
        end: s.end,
      }));
      this.draft.update((d) => {
        if (!d || d.date !== date) {
          return d; // the date changed again meanwhile
        }
        const hours = picked
          ? join([...current, picked])
          : d.hoursEdited
            ? d.hours
            : current.map((h) => ({ ...h }));
        return {
          ...d,
          week,
          current,
          hours,
          shift: current[0] ? `${current[0].start}-${current[0].end}` : '',
        };
      });
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.loadingDay.set(false);
    }
  }

  private dateText(date: string): string {
    return new Date(`${date}T12:00:00`).toLocaleDateString('en-US', {
      weekday: 'short',
      month: 'short',
      day: 'numeric',
    });
  }
}

function isWeekend(date: string): boolean {
  const day = new Date(`${date}T12:00:00`).getDay();
  return day === 0 || day === 6;
}

/** Joins overlapping or touching times: 9–12 and 11–14 become 9–14. */
export function join(hours: Hours[]): Hours[] {
  const sorted = [...hours].sort((a, b) => minutes(a.start) - minutes(b.start));
  const joined: Hours[] = [];
  for (const h of sorted) {
    const last = joined.at(-1);
    if (last && minutes(h.start) <= minutes(last.end)) {
      if (minutes(h.end) > minutes(last.end)) {
        last.end = h.end;
      }
    } else {
      joined.push({ ...h });
    }
  }
  return joined;
}
