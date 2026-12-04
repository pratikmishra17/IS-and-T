import { inStockOrder } from './inventory';

describe('inStockOrder', () => {
  it('puts computers first, then monitors, keyboards, mice, webcams and anything else', () => {
    const names = [
      'Webcam',
      'HDMI cable',
      'Mouse',
      'Keyboard',
      'Ultrawide',
      'Dual Monitors',
      '14" Laptop',
      'Office PC',
      'Macbook',
    ];
    expect(inStockOrder(names, (name) => name)).toEqual([
      '14" Laptop',
      'Office PC',
      'Macbook',
      'Ultrawide',
      'Dual Monitors',
      'Keyboard',
      'Mouse',
      'Webcam',
      'HDMI cable',
    ]);
  });
});
