import { formatDecimal, formatMoney } from '@/format/money';

describe('formatMoney', () => {
  it('shows the amount as the API sent it, with the thousands grouped', () => {
    expect(formatMoney({ amount: '650.00', currency: 'ETB' })).toBe('ETB 650.00');
    expect(formatMoney({ amount: '7200.00', currency: 'ETB' })).toBe('ETB 7,200.00');
    expect(formatMoney({ amount: '1234567.50', currency: 'ETB' })).toBe('ETB 1,234,567.50');
    expect(formatMoney({ amount: '85000', currency: 'UGX' })).toBe('UGX 85,000');
  });

  it('never rounds or reformats the fraction, and keeps a sign', () => {
    expect(formatDecimal('0.10')).toBe('0.10');
    expect(formatDecimal('999.999')).toBe('999.999');
    expect(formatDecimal('-1000.00')).toBe('-1,000.00');
    // A value beyond any floating-point precision stays exact.
    expect(formatDecimal('90071992547409930.01')).toBe('90,071,992,547,409,930.01');
  });

  it('shows anything that is not a decimal string unchanged', () => {
    expect(formatDecimal('1e3')).toBe('1e3');
    expect(formatDecimal('')).toBe('');
  });
});
