import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TimeBlock } from '../services/schedule';
import { TeamHoursCompare } from './team-hours-compare';

@Component({
  imports: [TeamHoursCompare],
  template: `<app-team-hours-compare
    [semesterId]="1"
    [studentId]="1"
    studentName="Sam Lee"
    [shifts]="shifts()"
    [classes]="[]"
  />`,
})
class Host {
  readonly shifts = signal<TimeBlock[]>([{ day: 'MONDAY', start: '09:00', end: '12:00' }]);
}

describe('TeamHoursCompare', () => {
  it('loads the other students only when asked, and shows their shifts and classes', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    const page: HTMLElement = fixture.nativeElement;
    http.expectNone('/api/admin/schedule/week');

    page.querySelector<HTMLInputElement>('input[type="checkbox"]')!.click();
    http.expectOne('/api/admin/schedule/week').flush({
      students: [
        { studentId: 1, name: 'Sam Lee' },
        { studentId: 2, name: 'Rita Diaz' },
      ],
    });
    await new Promise((resolve) => setTimeout(resolve));
    http
      .expectOne((r) => r.url === '/api/admin/schedule/students/2')
      .flush({
        studentId: 2,
        studentName: 'Rita Diaz',
        shifts: [{ day: 'TUESDAY', start: '10:00', end: '14:00' }],
        classes: [{ day: 'MONDAY', start: '09:00', end: '10:00' }],
      });
    await new Promise((resolve) => setTimeout(resolve));
    fixture.detectChanges();
    await fixture.whenStable();

    const rita = page.querySelector('[data-student="2"]')!;
    expect(rita.textContent).toContain('4 h');
    expect(rita.querySelector('[title="Rita Diaz: shift 10:00–14:00"]')).not.toBeNull();
    expect(rita.querySelector('[title="Rita Diaz: class 09:00–10:00"]')).not.toBeNull();

    [...page.querySelectorAll('button')]
      .find((b) => b.textContent?.trim() === 'Rita Diaz')!
      .click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(page.querySelector('[data-student="2"]')).toBeNull();
    expect(page.querySelector('[data-student="1"]')).not.toBeNull();
  });
});
