import {
  Component,
  ElementRef,
  Injectable,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';

/** Who to tell by email about an assignment. */
export interface Notify {
  student: boolean;
  admins: boolean;
}

interface Question {
  taskTitle: string;
  studentName: string;
  resolve: (answer: Notify | null) => void;
}

/**
 * Asks, before a task is given to someone, who should hear about it by email: the student, the
 * admins, both or nobody. Used wherever a task is assigned (the task form, and dragging a task onto
 * someone's row):
 *   const notify = await notice.ask('Printer offline', 'Rita Diaz');
 *   if (notify) { await api.assign(id, studentId, notify); }   // null means Cancel
 * The dialog (AssignNoticeDialog) is placed once in each layout.
 */
@Injectable({ providedIn: 'root' })
export class AssignNotice {
  readonly current = signal<Question | null>(null);

  ask(taskTitle: string, studentName: string): Promise<Notify | null> {
    return new Promise((resolve) => this.current.set({ taskTitle, studentName, resolve }));
  }

  answer(notify: Notify | null): void {
    const question = this.current();
    this.current.set(null);
    question?.resolve(notify);
  }
}

@Component({
  selector: 'app-assign-notice-dialog',
  template: `
    <dialog
      #dialog
      class="app-dialog w-[min(28rem,calc(100vw-2rem))] rounded-3xl p-0"
      aria-labelledby="assign-notice-title"
      (close)="notice.answer(null)"
    >
      @if (notice.current(); as q) {
        <form
          class="p-6"
          (submit)="
            $event.preventDefault(); notice.answer({ student: student(), admins: admins() })
          "
        >
          <h2 id="assign-notice-title" class="text-lg font-semibold text-slate-900">
            Give “{{ q.taskTitle }}” to {{ q.studentName }}?
          </h2>
          <fieldset class="mt-4">
            <legend class="text-sm font-medium text-slate-700">
              Who should get an email about it?
            </legend>
            <label class="mt-2 flex items-center gap-2 text-sm text-slate-800">
              <input
                type="checkbox"
                name="notify-student"
                [checked]="student()"
                (change)="student.set($any($event.target).checked)"
              />
              {{ q.studentName }}
            </label>
            <label class="mt-2 flex items-center gap-2 text-sm text-slate-800">
              <input
                type="checkbox"
                name="notify-admins"
                [checked]="admins()"
                (change)="admins.set($any($event.target).checked)"
              />
              The admins
            </label>
            <p class="mt-2 text-xs text-slate-500">
              @if (!student() && !admins()) {
                Nobody will be emailed. The task still shows on {{ q.studentName }}’s Tasks page.
              } @else if (student() && admins()) {
                {{ q.studentName }} and every active admin will be emailed.
              } @else if (student()) {
                Only {{ q.studentName }} will be emailed.
              } @else {
                Only the admins will be emailed.
              }
            </p>
          </fieldset>
          <div class="mt-6 flex justify-end gap-2">
            <button type="button" class="btn btn-quiet" (click)="notice.answer(null)">
              Cancel
            </button>
            <button type="submit" class="btn submit-button text-white">Assign</button>
          </div>
        </form>
      }
    </dialog>
  `,
})
export class AssignNoticeDialog {
  protected readonly notice = inject(AssignNotice);
  protected readonly student = signal(true);
  protected readonly admins = signal(false);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    // Open exactly while a question is waiting; each question starts from the usual choice.
    effect(() => {
      const dialog = this.dialog().nativeElement;
      if (this.notice.current() && !dialog.open) {
        this.student.set(true);
        this.admins.set(false);
        dialog.showModal();
      } else if (!this.notice.current() && dialog.open) {
        dialog.close();
      }
    });
  }
}
