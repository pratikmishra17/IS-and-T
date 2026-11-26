import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Auth } from '../../services/auth';
import { errorMessage } from '../../services/errors';
import { inStockOrder } from '../../services/inventory';
import { PortalApi, StockLookup } from '../../services/portal';
import { remembered } from '../../services/remember';

/** User portal: Inventory (/inventory). Read-only: find an item and see which room has it. */
@Component({
  selector: 'app-inventory',
  imports: [FormsModule],
  templateUrl: './inventory.html',
})
export class Inventory implements OnInit {
  private readonly api = inject(PortalApi);
  protected readonly auth = inject(Auth);

  protected readonly items = signal<StockLookup[] | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly search = remembered('stock.search', '', { session: true });
  protected readonly category = remembered('stock.category', 'all');
  /** Only what's in this room. Starts on all rooms every visit. */
  protected readonly room = signal('all');

  protected readonly categories = computed(() =>
    [...new Set((this.items() ?? []).map((item) => item.category))].sort(),
  );
  protected readonly rooms = computed(() =>
    [
      ...new Set(
        (this.items() ?? []).flatMap((item) =>
          item.rooms.filter((room) => room.quantity > 0).map((room) => room.label),
        ),
      ),
    ].sort(),
  );
  protected readonly shown = computed(() => {
    const query = this.search().trim().toLowerCase();
    return inStockOrder(this.items() ?? [], (item) => item.name)
      .filter((item) => this.category() === 'all' || item.category === this.category())
      .filter(
        (item) =>
          this.room() === 'all' ||
          item.rooms.some((room) => room.label === this.room() && room.quantity > 0),
      )
      .filter(
        (item) =>
          !query ||
          [
            item.name,
            item.category,
            item.manufacturer ?? '',
            item.model ?? '',
            ...Object.values(item.details),
          ].some((value) => value.toLowerCase().includes(query)),
      );
  });

  async ngOnInit(): Promise<void> {
    try {
      this.items.set(await this.api.stock());
    } catch (error) {
      this.error.set(errorMessage(error));
    }
  }
}
