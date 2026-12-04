import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Category, Item, StorageLocation } from '../../../services/inventory';
import { BulkAddItems } from './bulk-add-items';

describe('BulkAddItems', () => {
  async function settle(fixture: {
    detectChanges(): void;
    whenStable(): Promise<unknown>;
  }): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('adds items from different categories, and keeps only a refused one on the form', async () => {
    HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
      this.setAttribute('open', '');
    };
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(BulkAddItems);
    fixture.componentRef.setInput('open', true);
    fixture.componentRef.setInput('categories', [
      { id: 1, name: 'Laptops', itemCount: 0 },
      { id: 2, name: 'Monitors', itemCount: 0 },
    ] as Category[]);
    fixture.componentRef.setInput('locations', [{ id: 7, label: 'BH 310' }] as StorageLocation[]);
    const results: { items: Item[]; finished: boolean }[] = [];
    fixture.componentInstance.added.subscribe((result) => results.push(result));
    fixture.componentInstance.reset(1);
    fixture.detectChanges();
    await settle(fixture);
    const page: HTMLElement = fixture.nativeElement;
    const click = async (text: string) => {
      [...page.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!.click();
      await settle(fixture);
    };
    const type = async (index: number, value: string) => {
      const box = page.querySelectorAll<HTMLInputElement>('input[aria-label="Item name"]')[index];
      box.value = value;
      box.dispatchEvent(new Event('input'));
      await settle(fixture);
    };

    await type(0, 'Dell PC');
    const qty = page.querySelector<HTMLInputElement>('input[aria-label="How many in stock"]')!;
    qty.value = '3';
    qty.dispatchEvent(new Event('input'));
    await click('+ Add another category');
    const second = page.querySelectorAll<HTMLSelectElement>('select[id^="bulk-category"]')[1];
    second.value = second.options[2].value;
    second.dispatchEvent(new Event('change'));
    await type(1, 'Ultrawide');
    await click('Add items');

    const first = http.expectOne('/api/admin/inventory/items');
    expect(first.request.body).toMatchObject({
      categoryId: 1,
      name: 'Dell PC',
      startingQuantity: 3,
      startingLocationId: 7,
    });
    first.flush({ id: 50, name: 'Dell PC' });
    await settle(fixture);
    const next = http.expectOne('/api/admin/inventory/items');
    expect(next.request.body).toMatchObject({
      categoryId: 2,
      name: 'Ultrawide',
      startingQuantity: null,
      startingLocationId: null,
    });
    next.flush({ message: 'That name is already used.' }, { status: 409, statusText: 'Conflict' });
    await settle(fixture);

    expect(results).toEqual([{ items: [{ id: 50, name: 'Dell PC' }], finished: false }]);
    const left = [...page.querySelectorAll<HTMLInputElement>('input[aria-label="Item name"]')].map(
      (box) => box.value,
    );
    expect(left).toEqual(['Ultrawide']);
  });
});
