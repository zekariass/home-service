import { qrMatrix } from '../qr';

describe('qrMatrix', () => {
  it('encodes the check-in value into a square of dark runs, with the finder patterns in the corners', () => {
    const matrix = qrMatrix('fakeQrValue_0123456789abcdef');
    expect(matrix).not.toBeNull();
    const { modules, rows } = matrix!;
    expect(rows).toHaveLength(modules);
    expect(modules).toBeGreaterThanOrEqual(21);
    // The top-left finder pattern: a row of seven dark modules, then a light one.
    expect(rows[0][0]).toEqual({ start: 0, length: 7 });
    for (const runs of rows) {
      for (const run of runs) {
        expect(run.start + run.length).toBeLessThanOrEqual(modules);
      }
    }
  });

  it('draws nothing for an empty value', () => {
    expect(qrMatrix('')).toBeNull();
  });
});
