export type TracePoint = { latitude: number; longitude: number; eventTime: string; speedKph?: number | null };
export function validTracePoint(p: TracePoint) {
  return Number.isFinite(p.latitude) && Number.isFinite(p.longitude) && Math.abs(p.latitude) <= 90 && Math.abs(p.longitude) <= 180 && !(p.latitude === 0 && p.longitude === 0) && Number.isFinite(Date.parse(p.eventTime));
}
export function traceDistance(a: TracePoint, b: TracePoint) {
  const rad = Math.PI / 180, dp = (b.latitude - a.latitude) * rad, dl = (b.longitude - a.longitude) * rad;
  const h = Math.sin(dp / 2) ** 2 + Math.cos(a.latitude * rad) * Math.cos(b.latitude * rad) * Math.sin(dl / 2) ** 2;
  return 12742000 * Math.asin(Math.sqrt(Math.max(0, Math.min(1, h))));
}
/** A line is evidence between nearby observations, never a reconstruction through a long reporting gap. */
export function traceBreak(a: TracePoint, b: TracePoint) {
  if (!validTracePoint(a) || !validTracePoint(b)) return true;
  const seconds = (Date.parse(b.eventTime) - Date.parse(a.eventTime)) / 1000;
  return seconds <= 0 || seconds > 300 || traceDistance(a, b) > seconds * (250 / 3.6);
}
export function traceGeometry(points: TracePoint[]) {
  const breaks: number[] = [], cumulative = [0];
  for (let i = 1; i < points.length; i++) {
    const broken = traceBreak(points[i - 1], points[i]);
    if (broken) breaks.push(i);
    const distance = broken ? 0 : traceDistance(points[i - 1], points[i]);
    // Parked drift does not accumulate as travelled distance.
    cumulative.push(cumulative[i - 1] + (Math.max(points[i - 1].speedKph ?? 0, points[i].speedKph ?? 0) > 3 || distance >= 150 ? distance : 0));
  }
  return { breaks, cumulative };
}
