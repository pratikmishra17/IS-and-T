import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TimeBlock, timeLabel, timeOptions } from '../services/schedule';
import { TimeBlocksEditor } from './time-blocks-editor';

@Component({
  imports: [TimeBlocksEditor],
  template: `<app-time-blocks-editor [(blocks)]="blocks" [weekdaysOnly]="true" />`,
})
class Host {
  readonly blocks = signal<TimeBlock[]>([]);
}

describe('time choices', () => {
  it('offers quarter hours in AM and PM, and keeps a saved time that is not on the list', () => {
    expect(timeLabel('00:15')).toBe('12:15 AM');
    expect(timeLabel('13:30')).toBe('1:30 PM');
    expect(timeOptions('09:00').some((t) => t.value === '09:05')).toBe(false);
    const values = timeOptions('09:05').map((t) => t.value);
    expect(values.indexOf('09:05')).toBe(values.indexOf('09:00') + 1);
  });
});

describe('TimeBlocksEditor', () => {
  it('shows each saved row on its own day, not the first day of the list', () => {
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.blocks.set([
      { day: 'WEDNESDAY', start: '09:00', end: '11:30' },
      { day: 'THURSDAY', start: '12:00', end: '17:00' },
    ]);
    fixture.detectChanges();

    const days = [
      ...(fixture.nativeElement as HTMLElement).querySelectorAll<HTMLSelectElement>(
        'select[id*="-day-"]',
      ),
    ].map((select) => select.value);
    expect(days).toEqual(['WEDNESDAY', 'THURSDAY']);
  });

  it('changes a row’s day when another one is picked', () => {
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.blocks.set([{ day: 'MONDAY', start: '09:00', end: '12:00' }]);
    fixture.detectChanges();

    const select: HTMLSelectElement = (fixture.nativeElement as HTMLElement).querySelector(
      'select',
    )!;
    select.value = 'FRIDAY';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    expect(fixture.componentInstance.blocks()).toEqual([
      { day: 'FRIDAY', start: '09:00', end: '12:00' },
    ]);
    expect(select.value).toBe('FRIDAY');
  });
});
