import { DatePipe } from '@angular/common';
import { Component, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Semester } from '../../services/calendar';
import { errorMessage } from '../../services/errors';
import { InventoryApi } from '../../services/inventory';
import { plannedInOrder } from '../../services/inventory';
import { remembered } from '../../services/remember';
import { MyScheduleApi, Week } from '../../services/schedule';
import { SettingsApi } from '../../services/settings';
import {
  AdminTaskApi,
  STATUS_LABEL,
  Task,
  TaskEvent,
  TaskStatus,
  PlannedItem,
  CreatedBy,
} from '../../services/tasks';
import {
  TASK_ACCESS_LABEL,
  TeamAccess,
  TeamApi,
  TeamInventoryApi,
  TeamSettingsApi,
  TeamTaskApi,
} from '../../services/team';
import { addDays, mondayOf } from '../../ui/month-picker';
import { DayTimeline, NewTaskAt } from '../../ui/planner/day-timeline';
import { NewTaskOn, WeekBoard, busyWeekendDays } from '../../ui/planner/week-board';
import { SidePanel } from '../../ui/side-panel';
import { TaskPanels } from '../../ui/task-panels';
import { AssignNotice } from '../../ui/assign-notice';
import { Toasts } from '../../ui/toast';

type View = 'day' | 'week' | 'tasks';
type ListFilter = 'open' | 'mine' | 'unassigned' | 'all';

/**
 * Student portal: Team (/team). Everyone's shifts and tasks, like the admin Planner:
 * - Day and Week: the same views as the admin portal. Dragging across your own row asks for a
 *   change (the shared "Ask for a change" form: time off, or different hours that day or every week).
 * - Tasks: every task of the semester, filterable.
 * Opening a task shows it with what you may do: "I can do this" (a task nobody has becomes yours;
 * for someone else's, the admins get an offer), mark it done (yours, or anyone's with "View + mark
 * done" access), and, with "Edit tasks" access, plan it with the same form admins use.
 */
@Component({
  selector: 'app-team',
  imports: [DatePipe, FormsModule, DayTimeline, WeekBoard, SidePanel, TaskPanels],
  // The admin task form, pointed at the student endpoints (the backend checks the access)
  providers: [
    { provide: AdminTaskApi, useClass: TeamTaskApi },
    { provide: InventoryApi, useClass: TeamInventoryApi },
    { provide: SettingsApi, useClass: TeamSettingsApi },
  ],
  templateUrl: './team.html',
  // The week board needs the room: page-wide tells the page frame to use the full width
  host: { class: 'page-wide block' },
})
export class Team implements OnInit {
  private readonly api = inject(TeamApi);
  private readonly taskApi = inject(AdminTaskApi);
  private readonly scheduleApi = inject(MyScheduleApi);
  private readonly notice = inject(AssignNotice);
  private readonly toasts = inject(Toasts);
  /** The Day and Week calendars show what's still to do: a task leaves them once it's done. */
  protected readonly calendarTasks = computed(() =>
    this.tasks().filter((task) => task.status !== 'COMPLETED' && task.status !== 'NOT_COMPLETED'),
  );

  protected readonly taskPanels = viewChild(TaskPanels);

  protected readonly today = new Date().toLocaleDateString('en-CA');
  protected readonly tabs: { id: View; label: string }[] = [
    { id: 'day', label: 'Day' },
    { id: 'week', label: 'Week' },
    { id: 'tasks', label: 'Tasks' },
  ];
  /** Every visit starts on today's Day view. */
  protected readonly view = signal<View>('day');
  protected readonly date = signal(this.today);
  protected readonly weekStart = computed(() => mondayOf(this.date()));

  protected readonly access = signal<TeamAccess | null>(null);
  protected readonly week = signal<Week | null>(null);
  protected readonly tasks = signal<Task[]>([]);
  protected readonly loading = signal(true);
  protected readonly highlight = signal<number | null>(null);
  private loadedWeek: string | null = null;

  // The semester's tasks
  protected readonly semesters = signal<Semester[]>([]);
  protected readonly semesterId = signal<number | null>(null);
  protected readonly semesterTasks = signal<Task[]>([]);
  protected readonly listFilter = remembered<ListFilter>('team.filter', 'open', {
    allowed: ['open', 'mine', 'unassigned', 'all'],
  });
  protected readonly search = signal('');

  // Requests

  // The open task
  protected readonly plannedInOrder = plannedInOrder;
  /** Items not fully used on the open task: planned item id → how many were used. */
  protected readonly used = signal<Record<number, number>>({});
  /** Who made the open task. */
  protected readonly createdBy = signal<CreatedBy | null>(null);
  protected readonly selected = signal<Task | null>(null);
  protected readonly history = signal<TaskEvent[]>([]);
  protected offerNote = '';
  protected outcomeNotes = '';
  protected readonly busy = signal(false);

  // A shift change being written

  // ---- What's shown ----

  protected readonly me = computed(() => this.access()?.studentId ?? null);
  protected readonly canComplete = computed(
    () => this.access()?.access === 'COMPLETE' || this.access()?.access === 'EDIT',
  );
  protected readonly canEdit = computed(() => this.access()?.access === 'EDIT');
  protected readonly accessLabel = computed(() =>
    this.access() ? TASK_ACCESS_LABEL[this.access()!.access] : '',
  );
  protected readonly accessHelp = computed(() => {
    switch (this.access()?.access) {
      case 'EDIT':
        return 'You can see everyone’s shifts and tasks, mark tasks done, and plan tasks: add, change, assign and cancel them.';
      case 'COMPLETE':
        return 'You can see everyone’s shifts and tasks and mark any task done. Offer to take a task with “I can do this”.';
      default:
        return 'You can see everyone’s shifts and tasks. Offer to take a task with “I can do this”. Drag a task nobody has onto your own row on the Day view to take it.';
    }
  });
  protected readonly isThisWeek = computed(() => this.weekStart() === mondayOf(this.today));
  protected readonly showingToday = computed(() =>
    this.view() === 'day' ? this.date() === this.today : this.isThisWeek(),
  );
  protected readonly title = computed(() => {
    if (this.view() === 'day') {
      return new Date(`${this.date()}T12:00:00`).toLocaleDateString('en-US', {
        weekday: 'long',
        month: 'long',
        day: 'numeric',
        year: 'numeric',
      });
    }
    const start = new Date(`${this.weekStart()}T12:00:00`);
    const end = new Date(`${addDays(this.weekStart(), this.lastShownDay())}T12:00:00`);
    const month = (date: Date) => date.toLocaleDateString('en-US', { month: 'short' });
    return `${month(start)} ${start.getDate()} – ${start.getMonth() === end.getMonth() ? end.getDate() : month(end) + ' ' + end.getDate()}, ${end.getFullYear()}`;
  });
  /** The week board shows Monday–Friday plus any weekend day with something on it; the title ends on the last one. */
  private readonly lastShownDay = computed(() => {
    const week = this.week();
    const busy = week ? busyWeekendDays(week, this.tasks()) : new Set<string>();
    return busy.has(addDays(this.weekStart(), 6))
      ? 6
      : busy.has(addDays(this.weekStart(), 5))
        ? 5
        : 4;
  });

  /** The colours of a task's status badge. */
  protected statusTone(task: Task): string {
    return task.status === 'UNASSIGNED'
      ? 'bg-amber-100 text-amber-900'
      : task.status === 'COMPLETED'
        ? 'bg-teal-100 text-teal-900'
        : 'bg-slate-200 text-slate-700';
  }

  /** The semester's tasks, filtered. */
  protected readonly listed = computed(() => {
    const words = this.search().trim().toLowerCase();
    return this.semesterTasks().filter((task) => {
      const keep = {
        open: task.status === 'UNASSIGNED' || task.status === 'ASSIGNED',
        mine: task.assignee?.id === this.me(),
        unassigned: task.status === 'UNASSIGNED',
        all: true,
      }[this.listFilter()];
      const text = `${task.title} ${task.location} ${task.assignee?.name ?? ''}`.toLowerCase();
      return keep && (!words || text.includes(words));
    });
  });

  async ngOnInit(): Promise<void> {
    try {
      const [access, semesters] = await Promise.all([
        this.api.access(),
        this.scheduleApi.semesters(),
      ]);
      this.access.set(access);
      this.semesters.set(semesters);
      this.semesterId.set((semesters.find((s) => s.current) ?? semesters[0])?.id ?? null);
      await Promise.all([
        this.load(),
        this.view() === 'tasks' ? this.loadSemester() : Promise.resolve(),
      ]);
    } catch (error) {
      this.toasts.error(errorMessage(error));
    } finally {
      this.loading.set(false);
    }
  }

  // ---- Moving around ----

  protected async setView(view: View): Promise<void> {
    this.view.set(view);
    if (view === 'tasks') {
      await this.loadSemester();
    }
  }

  protected async move(steps: number): Promise<void> {
    this.date.set(addDays(this.date(), steps * (this.view() === 'day' ? 1 : 7)));
    await this.load();
  }

  protected async goToday(): Promise<void> {
    this.date.set(this.today);
    await this.load();
  }

  protected async openDay(date: string): Promise<void> {
    this.view.set('day');
    this.date.set(date);
    await this.load();
  }

  protected async pickSemester(id: number): Promise<void> {
    this.semesterId.set(Number(id));
    await this.loadSemester();
  }

  // ---- A task ----

  /** Things that may still have to come back after a task is done; more can be typed in. */
  protected readonly returnChoices = signal<string[]>(['Old laptop', 'Old PC']);
  protected readonly stillToReturn = signal<string[]>([]);
  protected otherReturn = '';

  protected toggleReturn(item: string): void {
    this.stillToReturn.update((items) =>
      items.includes(item) ? items.filter((i) => i !== item) : [...items, item],
    );
  }

  protected addOtherReturn(): void {
    const item = this.otherReturn.trim();
    if (!item) {
      return;
    }
    if (!this.returnChoices().includes(item)) {
      this.returnChoices.update((items) => [...items, item]);
    }
    if (!this.stillToReturn().includes(item)) {
      this.toggleReturn(item);
    }
    this.otherReturn = '';
  }

  protected async openTask(task: Task): Promise<void> {
    this.used.set({});
    this.createdBy.set(null);
    this.stillToReturn.set([]);
    this.returnChoices.set(['Old laptop', 'Old PC']);
    this.otherReturn = '';
    this.selected.set(task);
    this.history.set([]);
    this.offerNote = '';
    this.outcomeNotes = '';
    try {
      const detail = await this.api.detail(task.id);
      this.selected.set(detail.task);
      this.history.set(detail.history);
      this.createdBy.set(detail.createdBy ?? null);
    } catch (error) {
      this.toasts.error(errorMessage(error));
    }
  }

  /** Whether this person can finish the task, and so say how much of each item was used. */
  protected canFinish(task: Task): boolean {
    return this.isOpen(task) && (this.isMine(task) || this.canComplete());
  }

  protected usedOf(item: PlannedItem): number {
    return this.used()[item.id] ?? item.quantityPlanned;
  }

  /** A whole number from 0 to what was planned; the box shows what was kept. */
  protected setUsed(item: PlannedItem, box: HTMLInputElement): void {
    const value = Math.min(Math.max(Math.trunc(Number(box.value)) || 0, 0), item.quantityPlanned);
    box.value = String(value);
    this.used.update((used) => ({ ...used, [item.id]: value }));
  }

  /** What would go on the admins' Missing items list if the task were marked done now. */
  protected missing(task: Task): { name: string; count: number }[] {
    return plannedInOrder(task.items)
      .filter((item) => item.status === 'RESERVED' && this.usedOf(item) < item.quantityPlanned)
      .map((item) => ({ name: item.itemName, count: item.quantityPlanned - this.usedOf(item) }));
  }

  protected missingText(task: Task): string {
    return this.missing(task)
      .map((line) => `${line.count} × ${line.name}`)
      .join(', ');
  }

  protected isOpen(task: Task): boolean {
    return task.status === 'UNASSIGNED' || task.status === 'ASSIGNED';
  }

  protected isMine(task: Task): boolean {
    return task.assignee?.id === this.me();
  }

  /** "I can do this": a task nobody has becomes yours; for someone else's, the admins get an offer. */
  protected async offer(task: Task): Promise<void> {
    this.busy.set(true);
    try {
      const result = await this.api.offer(task.id, this.offerNote);
      this.toasts.success(
        result.claimed
          ? `“${task.title}” is yours.`
          : `Sent. An admin will decide whether “${task.title}” becomes yours.`,
      );
      this.selected.set(null);
      await this.refresh(result.task);
    } catch (error) {
      this.toasts.error(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected async finish(task: Task, done: boolean): Promise<void> {
    if (!done && !this.outcomeNotes.trim()) {
      this.toasts.error('Please say why it couldn’t be done.');
      return;
    }
    this.busy.set(true);
    try {
      const pending = done ? this.stillToReturn() : [];
      const short = done ? this.missingText(task) : '';
      const used = short
        ? Object.fromEntries(
            task.items
              .filter((item) => item.status === 'RESERVED')
              .map((item) => [item.id, this.usedOf(item)]),
          )
        : null;
      const saved = done
        ? await this.api.complete(task.id, this.outcomeNotes, pending, used)
        : await this.api.notCompleted(task.id, this.outcomeNotes);
      this.toasts.success(
        !done
          ? `“${task.title}” is marked as couldn’t be done.`
          : short
            ? `“${task.title}” is done. Missing: ${short}. The admins can see it.`
            : pending.length
              ? `“${task.title}” is done. Still to return: ${pending.join(', ')}. The admins can see it.`
              : `“${task.title}” is marked done.`,
      );
      this.selected.set(null);
      await this.refresh(saved);
    } catch (error) {
      this.toasts.error(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Edit access: the admin task form (pointed at the student endpoints). */
  protected editTask(task: Task): void {
    this.selected.set(null);
    void this.taskPanels()?.open(task);
  }

  protected newTask(): void {
    void this.taskPanels()?.openNew({
      date: this.view() === 'day' ? this.date() : this.isThisWeek() ? this.today : this.weekStart(),
    });
  }

  protected addTaskAt(at: NewTaskAt): void {
    this.addTaskOn({ ...at, date: this.date() });
  }

  protected addTaskOn(at: NewTaskOn): void {
    void this.taskPanels()?.openNew({
      date: at.date,
      startTime: at.startTime,
      minutes: at.minutes,
      student: at.student ? { id: at.student.studentId, name: at.student.name } : undefined,
      unassigned: at.unassigned,
    });
  }

  /**
   * A task dragged onto someone's row. With edit access it goes to them; otherwise the only drop
   * allowed is a task nobody has onto your own row, which takes it (the same as "Take it").
   */
  protected async moveTask(
    task: Task,
    student: { studentId: number; name: string } | null,
  ): Promise<void> {
    if (!this.canEdit()) {
      if (student?.studentId === this.me() && task.status === 'UNASSIGNED') {
        this.offerNote = '';
        await this.offer(task);
      }
      return;
    }
    // Giving it to someone: ask who should be emailed first (Cancel leaves the task where it was).
    // Yourself: no question and no email. Someone else: ask who should be emailed.
    const notify = !student
      ? undefined
      : student.studentId === this.me()
        ? { student: false, admins: false }
        : await this.notice.ask(task.title, student.name);
    if (notify === null) {
      return;
    }
    try {
      const saved = await this.taskApi.assign(task.id, student?.studentId ?? null, notify);
      this.toasts.success(
        student
          ? `“${task.title}” is now ${student.name}’s.`
          : `“${task.title}” is unassigned now.`,
      );
      saved.warnings.forEach((warning) => this.toasts.warning(warning));
      await this.refresh(saved.result);
    } catch (error) {
      this.toasts.error(errorMessage(error));
    }
  }

  protected label(status: TaskStatus): string {
    return STATUS_LABEL[status];
  }

  /** "AUTO_ASSIGNED" → "auto assigned", as the admin portal shows it. */
  protected eventLabel(type: string): string {
    return type.toLowerCase().replaceAll('_', ' ');
  }

  // ---- Loading ----

  /** After something changed: reload, and outline the task for a few seconds. */
  protected async refresh(task?: Task): Promise<void> {
    await Promise.all([
      this.load(true),
      this.view() === 'tasks' ? this.loadSemester() : Promise.resolve(),
    ]);
    if (task) {
      this.highlight.set(task.id);
      setTimeout(() => this.highlight.set(null), 6000);
    }
  }

  private async load(force = false): Promise<void> {
    const week = this.weekStart();
    if (!force && this.loadedWeek === week) {
      return;
    }
    try {
      const [schedule, tasks] = await Promise.all([
        this.api.week(week),
        this.api.tasks(week, addDays(week, 6)),
      ]);
      if (week === this.weekStart()) {
        this.week.set(schedule);
        this.tasks.set(tasks);
        this.loadedWeek = week;
      }
    } catch (error) {
      this.toasts.error(errorMessage(error));
    }
  }

  private async loadSemester(): Promise<void> {
    const semester = this.semesters().find((s) => s.id === this.semesterId());
    if (!semester) {
      return;
    }
    try {
      this.semesterTasks.set(await this.api.tasks(semester.startDate, semester.endDate));
    } catch (error) {
      this.toasts.error(errorMessage(error));
    }
  }
}
