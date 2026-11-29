export type CalibrationPoint = [number, number];

export function parseCalibration(text: string, capacity?: number, range?: number): CalibrationPoint[] {
  const lines = text.replace(/^\uFEFF/, "").trim().split(/\r?\n/).filter(line => line.trim());
  if (/^(raw|level|sensor)[,;\t]/i.test(lines[0] ?? "")) lines.shift();
  const points = lines.map(line => line.split(/[,;\t]/).map(cell => cell.trim()));
  if (points.length < 2 || points.length > 256) throw Error("Enter 2–256 measured raw / litre pairs.");
  let previousRaw = -Infinity, previousLitres = -Infinity;
  return points.map((cells, index) => {
    const [raw, litres] = cells.map(Number);
    if (cells.length !== 2 || cells.some(cell => !cell) || !Number.isFinite(raw) || !Number.isFinite(litres)) throw Error(`Row ${index + 1}: enter a raw value and litres.`);
    if (raw < 0 || litres < 0 || raw <= previousRaw || litres < previousLitres) throw Error(`Row ${index + 1}: raw values must increase and litres must not decrease.`);
    if (capacity !== undefined && litres > capacity || range !== undefined && raw > range) throw Error(`Row ${index + 1}: value exceeds the tank capacity or sensor range.`);
    previousRaw = raw; previousLitres = litres;
    return [raw, litres];
  });
}
