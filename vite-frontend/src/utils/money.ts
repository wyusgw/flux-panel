export function fitsMoneyColumn(value: number): boolean {
  return Number.isFinite(value) && Math.abs(value) < 100_000_000 && Number(value.toFixed(2)) === value;
}
