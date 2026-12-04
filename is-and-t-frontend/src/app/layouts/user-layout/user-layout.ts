import { Component, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { Navbar } from '../../components/navbar/navbar';
import { PageShell } from '../../components/page-shell/page-shell';
import { ConfirmDialog } from '../../ui/confirm';
import { AssignNoticeDialog } from '../../ui/assign-notice';
import { Theme } from '../../services/theme';
import { Toaster } from '../../ui/toast';

/** The frame around every user portal page: the glass background and the navbar. */
@Component({
  selector: 'app-user-layout',
  imports: [PageShell, Navbar, RouterOutlet, ConfirmDialog, AssignNoticeDialog, Toaster],
  template: `
    <app-page-shell>
      <app-navbar />
      <router-outlet />
    </app-page-shell>
    <app-confirm-dialog />
    <app-assign-notice-dialog />
    <app-toaster />
  `,
})
export class UserLayout {
  constructor() {
    // Teal accents and backdrop.
    inject(Theme).setPortal('user');
  }
}
