import { DatePipe } from '@angular/common';
import { Component, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Auth } from '../../services/auth';
import { Semester } from '../../services/calendar';
import { errorMessage } from '../../services/errors';
import { MyWeek, PortalApi } from '../../services/portal';
import { ChangeRequestPanel } from '../../ui/change-request';
import { MyRequests } from '../../ui/my-requests';
import { Confirm } from '../../ui/confirm';
import { Toasts } from '../../ui/toast';
import {
  ALL_DAYS,
  Day,
  MyScheduleApi,
  StudentSchedule,
  TimeBlock,
  WEEKDAYS,
  dayName,
  mergeShifts,
  totalHours,
} from '../../services/schedule';
import { TimeBlocksEditor } from '../../ui/time-blocks-editor';
import { ShiftWeekEditor } from '../../ui/shift-week-editor';

function isApproved(schedule: StudentSchedule | null): boolean {
  return (
    schedule?.request?.status === 'APPROVED' ||
    schedule?.request?.status === 'APPROVED_WITH_CHANGES'
  );
}

/** Whether two lists cover the same weekly hours, in any order. */
function sameHours(a: TimeBlock[], b: TimeBlock[]): boolean {
  const key = (blocks: TimeBlock[]) =>
    mergeShifts(blocks)
      .map((block) => `${block.day} ${block.start} ${block.end}`)
      .join();
  return key(a) === key(b);
}

/**
 * User portal: My schedule (/schedule). The student sees their week, enters class times and the
 * hours they'd like to work (and submits them), and on the same My hours tab asks for a change (time off
 * or different hours) and follows the answers.
 */
@Component({
  selector: 'app-schedule',
  imports: [
    DatePipe,
    FormsModule,
    TimeBlocksEditor,
    ShiftWeekEditor,
    ChangeRequestPanel /*, MyRequests (hidden for now, see schedule.html) */,
  ],
  templateUrl: './schedule.html',
})
export class Schedule implements OnInit {
  private readonly api = inject(MyScheduleApi);
  private readonly portal = inject(PortalApi);
  private readonly confirm = inject(Confirm);
  private readonly toasts = inject(Toasts);

  /** How each part is shown. Every visit starts on the list, whatever was picked last time. */
  protected readonly weekView = signal<'list' | 'calendar'>('list');
  protected readonly classesView = signal<'list' | 'calendar'>('list');
  protected readonly preferredView = signal<'list' | 'calendar'>('list');
  protected readonly allDays = ALL_DAYS;
  protected readonly weekdays = WEEKDAYS;

  /** Every visit starts on My week. */
  protected readonly tab = signal<'week' | 'hours'>('week');

  // My requests: the shared "Ask for a change" form and the list of what was asked
  protected readonly changePanel = viewChild.required(ChangeRequestPanel);
  protected readonly myRequests = viewChild<MyRequests>('myRequests');

  // Calendar subscription
  protected readonly calendarLink = signal<{ url: string; webcalUrl: string } | null>(null);
  protected readonly week = signal<MyWeek | null>(null);
  protected readonly semesterHours = signal<{ weekStart: string; hours: number }[]>([]);
  protected readonly today = new Date().toLocaleDateString('en-CA');
  protected readonly auth = inject(Auth);

  protected readonly semesters = signal<Semester[]>([]);
  protected readonly semesterId = signal<number | null>(null);
  protected readonly schedule = signal<StudentSchedule | null>(null);
  protected readonly classes = signal<TimeBlock[]>([]);
  protected readonly preferred = signal<TimeBlock[]>([]);
  protected readonly loading = signal(true);
  protected readonly busy = signal(false);
  protected readonly message = signal<string | null>(null);
  protected readonly error = signal<string | null>(null);

  /** Approved shifts grouped by weekday, for the "Your shifts" list. */
  protected readonly shiftsByDay = computed(() =>
    WEEKDAYS.map((day) => ({
      day: dayName(day),
      blocks: (this.schedule()?.shifts ?? []).filter((block) => block.day === day),
    })).filter((group) => group.blocks.length > 0),
  );
  /** Approved, with shifts to show: "Hours you'd like to work" then follows what the admin approved. */
  protected readonly showingApproved = computed(() => {
    const schedule = this.schedule();
    return isApproved(schedule) && schedule!.shifts.length > 0;
  });
  /** The student has edited the approved hours, which only an admin can make real. */
  protected readonly hoursChanged = computed(
    () => this.showingApproved() && sameHours(this.preferred(), this.schedule()!.shifts) === false,
  );
  /** A change needs hours to change: approved shifts, or hours already sent for approval. */
  protected readonly canAskForChange = computed(() => {
    const schedule = this.schedule();
    return (
      !!schedule &&
      (schedule.shifts.length > 0 || (!!schedule.request && schedule.preferred.length > 0))
    );
  });
  /** Approved and nothing edited yet, so there is no change to send. */
  protected readonly nothingToChange = computed(
    () =>
      this.showingApproved() &&
      !this.hoursChanged() &&
      sameHours(this.classes(), this.schedule()!.classes),
  );
  /** Monday to Friday, plus a weekend day an approved shift falls on. */
  protected readonly preferredDays = computed(() =>
    ALL_DAYS.filter(
      (day) => WEEKDAYS.includes(day) || this.preferred().some((block) => block.day === day),
    ),
  );
  protected readonly preferredHours = computed(
    () => Math.round(totalHours(this.preferred()) * 10) / 10,
  );

  /**
   * The shown week as a calendar: its shifts as blocks, its tasks drawn underneath (amber), one
   * column per shown day headed with its date.
   */
  protected readonly weekCalendar = computed(() => {
    const week = this.week();
    if (!week) {
      return null;
    }
    const days = this.shownDays(week);
    const dayOf = (date: string): Day => ALL_DAYS[(new Date(`${date}T12:00:00`).getDay() + 6) % 7];
    const labels: Partial<Record<Day, string>> = {};
    const shifts: TimeBlock[] = [];
    const tasks: TimeBlock[] = [];
    let today: Day | null = null;
    for (const day of days) {
      const weekday = dayOf(day.date);
      if (day.date === this.today) {
        today = weekday;
      }
      labels[weekday] = new Date(`${day.date}T12:00:00`).toLocaleDateString('en-US', {
        weekday: 'short',
        day: 'numeric',
      });
      day.shifts.forEach((shift) =>
        shifts.push({
          day: weekday,
          start: shift.start,
          end: shift.end,
          label: shift.extra ? 'Extra' : undefined,
        }),
      );
      day.tasks
        .filter((task) => task.status !== 'COMPLETED' && task.status !== 'NOT_COMPLETED')
        .forEach((task) =>
          tasks.push({ day: weekday, start: task.startTime, end: task.endTime, label: task.title }),
        );
    }
    return { days: days.map((day) => dayOf(day.date)), labels, shifts, tasks, today };
  });

  async ngOnInit(): Promise<void> {
    try {
      this.week.set(await this.portal.week());
      const semesters = await this.api.semesters();
      this.semesters.set(semesters);
      const first = semesters.find((semester) => semester.current) ?? semesters[0];
      if (first) {
        await this.load(first.id);
      }
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.loading.set(false);
    }
  }

  protected async load(semesterId: number): Promise<void> {
    this.semesterId.set(semesterId);
    this.message.set(null);
    this.error.set(null);
    const [schedule, hours] = await Promise.all([
      this.api.get(semesterId),
      this.portal.semesterHours(semesterId),
    ]);
    this.show(schedule);
    // Changing existing hours starts on the calendar, to see them next to the classes.
    this.preferredView.set(schedule.shifts.length > 0 ? 'calendar' : 'list');
    this.semesterHours.set(hours);
  }

  protected async moveWeek(weeks: number): Promise<void> {
    const start = this.week()?.start;
    if (weeks === 0 || !start) {
      this.week.set(await this.portal.week());
      return;
    }
    const date = new Date(`${start}T12:00:00`);
    date.setDate(date.getDate() + 7 * weeks);
    this.week.set(await this.portal.week(date.toLocaleDateString('en-CA')));
  }

  protected async save(submit: boolean): Promise<void> {
    const semesterId = this.semesterId();
    if (semesterId === null) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    this.error.set(null);
    try {
      // Saving only class times must not replace what was originally asked for with the approved
      // hours. Requests are Monday to Friday; weekend shifts are the admin's to set.
      const keepRequest = !submit && this.showingApproved();
      const hours = keepRequest
        ? this.schedule()!.preferred
        : this.preferred().filter((block) => WEEKDAYS.includes(block.day));
      let schedule = await this.api.saveAvailability(semesterId, this.classes(), hours);
      if (submit) {
        schedule = await this.api.submit(semesterId);
      }
      this.show(schedule);
      this.semesterHours.set(await this.portal.semesterHours(semesterId));
      this.message.set(
        submit
          ? 'Submitted. Your current shifts stay until an admin approves, and you’ll get an email when they do.'
          : 'Saved.',
      );
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  // ---- Calendar subscription ----

  protected async showCalendarLink(): Promise<void> {
    try {
      this.calendarLink.set(await this.portal.calendarLink());
    } catch (error) {
      this.toasts.error(errorMessage(error));
    }
  }

  protected async copyCalendarLink(): Promise<void> {
    const link = this.calendarLink();
    if (link) {
      await navigator.clipboard.writeText(link.url);
      this.toasts.success('Link copied.');
    }
  }

  protected async newCalendarLink(): Promise<void> {
    const ok = await this.confirm.ask({
      title: 'Make a new link?',
      message:
        'The current link stops working, so calendars subscribed to it stop updating. Use this if you shared the link by mistake.',
      confirmLabel: 'Make a new link',
    });
    if (ok) {
      this.calendarLink.set(await this.portal.regenerateCalendarLink());
      this.toasts.success('New link ready. Subscribe to it again in your calendar app.');
    }
  }

  private show(schedule: StudentSchedule): void {
    this.schedule.set(schedule);
    this.classes.set(schedule.classes);
    this.preferred.set(
      isApproved(schedule) && schedule.shifts.length > 0 ? schedule.shifts : schedule.preferred,
    );
  }

  /** Whether the shown week is the one we're in now. */
  protected isThisWeek(week: MyWeek): boolean {
    return week.days.some((day) => day.date === this.today);
  }

  /** Monday–Friday, plus Saturday or Sunday only when something is on them (an extra shift, a task). */
  protected shownDays(week: MyWeek): MyWeek['days'] {
    return week.days.filter((day) => {
      const weekday = new Date(`${day.date}T12:00:00`).getDay();
      return (
        (weekday !== 0 && weekday !== 6) ||
        day.shifts.length > 0 ||
        day.tasks.length > 0 ||
        day.timeOff.length > 0
      );
    });
  }
}
