import { Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { errorMessage } from '../../../services/errors';
import { Category, InventoryApi, Item, StorageLocation } from '../../../services/inventory';
import { SidePanel } from '../../../ui/side-panel';

/** One item being typed. */
interface Row {
  key: number;
  name: string;
  lowStockThreshold: number | null;
  quantity: number | null;
  locationId: number | null;
  error: string | null;
}

/** A category and the items being added to it. */
interface Group {
  key: number;
  categoryId: number | null;
  rows: Row[];
}

/**
 * Adds many inventory items in one go: pick a category, type its items (with how many and which
 * room), then add another category. Items are saved one at a time, so if one is refused the others
 * are still added and only the refused one stays on the form, with the reason.
 */
@Component({
  selector: 'app-bulk-add-items',
  imports: [FormsModule, SidePanel],
  template: `
    <app-side-panel
      [open]="open()"
      [wide]="true"
      title="Add several items"
      (closed)="closed.emit()"
    >
      @if (open()) {
        <form class="space-y-4 text-sm" (ngSubmit)="save()" novalidate>
          <p class="text-slate-600">
            Choose a category and list its items. Add another category for items of a different
            kind.
          </p>

          @for (group of groups(); track group.key; let g = $index) {
            <fieldset
              class="rounded-2xl border border-white/70 bg-white/40 p-3"
              [attr.data-group]="g"
            >
              <legend class="sr-only">Category {{ g + 1 }}</legend>
              <div class="flex items-end gap-2">
                <div class="min-w-0 flex-1">
                  <label class="field-label" [for]="'bulk-category-' + group.key">Category</label>
                  <select
                    [id]="'bulk-category-' + group.key"
                    [name]="'category-' + group.key"
                    class="glass-input w-full rounded-xl px-3 py-2 text-sm"
                    [(ngModel)]="group.categoryId"
                  >
                    <option [ngValue]="null" disabled>Choose a category</option>
                    @for (category of categories(); track category.id) {
                      <option [ngValue]="category.id">{{ category.name }}</option>
                    }
                  </select>
                </div>
                @if (groups().length > 1) {
                  <button
                    type="button"
                    class="btn btn-quiet px-3 py-2 text-xs"
                    [attr.aria-label]="'Remove category ' + (g + 1)"
                    (click)="removeGroup(group)"
                  >
                    Remove
                  </button>
                }
              </div>

              <!-- Column headings, from sm up; on phones each box has its own label -->
              <div
                class="mt-3 hidden gap-2 text-xs font-medium text-slate-500 sm:grid sm:grid-cols-[minmax(0,1fr)_4.5rem_4.5rem_9.5rem_2.25rem]"
              >
                <span>Item name</span><span>Low at</span><span>How many</span><span>Room</span
                ><span></span>
              </div>
              <div class="mt-1 space-y-2">
                @for (row of group.rows; track row.key) {
                  <div>
                    <div
                      class="grid grid-cols-2 gap-2 sm:grid-cols-[minmax(0,1fr)_4.5rem_4.5rem_9.5rem_2.25rem]"
                    >
                      <input
                        [name]="'name-' + row.key"
                        class="glass-input col-span-2 min-w-0 rounded-xl px-3 py-2 sm:col-span-1"
                        maxlength="200"
                        placeholder="Item name"
                        aria-label="Item name"
                        [(ngModel)]="row.name"
                        [attr.aria-invalid]="!!row.error"
                      />
                      <input
                        [name]="'low-' + row.key"
                        type="number"
                        min="0"
                        max="100000"
                        class="glass-input min-w-0 rounded-xl px-2 py-2"
                        placeholder="Low at"
                        aria-label="Low stock at or below"
                        [(ngModel)]="row.lowStockThreshold"
                      />
                      <input
                        [name]="'qty-' + row.key"
                        type="number"
                        min="0"
                        max="100000"
                        class="glass-input min-w-0 rounded-xl px-2 py-2"
                        placeholder="How many"
                        aria-label="How many in stock"
                        [(ngModel)]="row.quantity"
                      />
                      <select
                        [name]="'room-' + row.key"
                        class="glass-input min-w-0 rounded-xl px-2 py-2 text-sm"
                        aria-label="Room"
                        [(ngModel)]="row.locationId"
                      >
                        @for (room of locations(); track room.id) {
                          <option [ngValue]="room.id">{{ room.label }}</option>
                        }
                      </select>
                      <button
                        type="button"
                        class="icon-button justify-self-end"
                        aria-label="Remove this item"
                        (click)="removeRow(group, row)"
                      >
                        ✕
                      </button>
                    </div>
                    @if (row.error) {
                      <p role="alert" class="mt-1 text-xs text-rose-800">{{ row.error }}</p>
                    }
                  </div>
                }
              </div>
              <button
                type="button"
                class="mt-2 text-sm font-medium text-teal-900 hover:underline"
                (click)="addRow(group)"
              >
                + Add another item
              </button>
            </fieldset>
          }

          <button type="button" class="btn btn-quiet w-full" (click)="addGroup()">
            + Add another category
          </button>
          @if (error()) {
            <p role="alert" class="rounded-2xl bg-rose-50/90 px-4 py-3 text-rose-900">
              {{ error() }}
            </p>
          }
          <div class="flex justify-end gap-2">
            <button type="button" class="btn btn-quiet" (click)="closed.emit()">Cancel</button>
            <button type="submit" class="btn submit-button text-white" [disabled]="saving()">
              {{ saving() ? 'Adding…' : 'Add items' }}
            </button>
          </div>
        </form>
      }
    </app-side-panel>
  `,
})
export class BulkAddItems {
  private readonly api = inject(InventoryApi);

  readonly open = input(false);
  readonly categories = input.required<Category[]>();
  readonly locations = input.required<StorageLocation[]>();
  readonly closed = output<void>();
  /** The items that were added; fires once, after saving, even if some were refused. */
  readonly added = output<{ items: Item[]; finished: boolean }>();

  protected readonly groups = signal<Group[]>([]);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  private nextKey = 0;

  /** A clean form, starting on this category. */
  reset(categoryId: number | null): void {
    this.error.set(null);
    this.groups.set([this.newGroup(categoryId)]);
  }

  protected addGroup(): void {
    this.groups.update((groups) => [...groups, this.newGroup(null)]);
  }

  protected removeGroup(group: Group): void {
    this.groups.update((groups) => groups.filter((other) => other !== group));
  }

  protected addRow(group: Group): void {
    // A new row starts in the room used just above, since items often go to the same place
    const room = group.rows.at(-1)?.locationId;
    group.rows = [...group.rows, this.newRow(room)];
    this.groups.update((groups) => [...groups]);
  }

  protected removeRow(group: Group, row: Row): void {
    group.rows = group.rows.filter((other) => other !== row);
    this.groups.update((groups) =>
      group.rows.length === 0 && groups.length > 1
        ? groups.filter((other) => other !== group)
        : [...groups],
    );
    if (group.rows.length === 0 && this.groups().includes(group)) {
      this.addRow(group);
    }
  }

  protected async save(): Promise<void> {
    this.error.set(null);
    const named = this.groups()
      .map((group) => ({ group, rows: group.rows.filter((row) => row.name.trim()) }))
      .filter(({ rows }) => rows.length > 0);
    if (named.length === 0) {
      this.error.set('Type at least one item name.');
      return;
    }
    if (named.some(({ group }) => group.categoryId === null)) {
      this.error.set('Choose a category for each group of items.');
      return;
    }
    this.saving.set(true);
    const items: Item[] = [];
    for (const { group, rows } of named) {
      for (const row of rows) {
        row.error = null;
        try {
          const quantity = row.quantity && row.quantity > 0 ? row.quantity : null;
          items.push(
            await this.api.saveItem({
              categoryId: group.categoryId,
              name: row.name.trim(),
              manufacturer: '',
              model: '',
              lowStockThreshold: row.lowStockThreshold ?? 0,
              attributes: {},
              startingQuantity: quantity,
              startingLocationId: quantity ? row.locationId : null,
            }),
          );
          group.rows = group.rows.filter((other) => other !== row);
        } catch (error) {
          row.error = errorMessage(error);
        }
      }
    }
    // Only what was refused stays on the form
    const left = this.groups().filter((group) => group.rows.some((row) => row.error));
    left.forEach((group) => (group.rows = group.rows.filter((row) => row.error)));
    this.groups.set(left);
    this.saving.set(false);
    this.added.emit({ items, finished: left.length === 0 });
  }

  private newGroup(categoryId: number | null): Group {
    return { key: this.nextKey++, categoryId, rows: [this.newRow()] };
  }

  private newRow(locationId?: number | null): Row {
    return {
      key: this.nextKey++,
      name: '',
      lowStockThreshold: null,
      quantity: null,
      locationId: locationId ?? this.locations()[0]?.id ?? null,
      error: null,
    };
  }
}
