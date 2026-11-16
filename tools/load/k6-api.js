// Smart Tracker API load profile for k6. Exercises the hot read paths a signed-in fleet user hits:
// session, live-map object page, dashboard snapshot, history directory and recent history.
// Credentials come from the environment and are never written to output.
//
//   k6 run -e API=https://api.example.test -e EMAIL=... -e PASSWORD=... \
//          -e VUS=50 -e DURATION=5m tools/load/k6-api.js --summary-export=api-summary.json
//
// Budgets (fail the run when exceeded): API p95 < 300 ms; live-map page p95 < 1000 ms; errors < 1 %.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend } from 'k6/metrics';

const API = __ENV.API || 'http://127.0.0.1:8080';
const liveMap = new Trend('live_map_page_ms', true);
const session = new Trend('session_ms', true);
const dashboard = new Trend('dashboard_snapshot_ms', true);

export const options = {
  scenarios: {
    viewers: { executor: 'constant-vus', vus: Number(__ENV.VUS || 20), duration: __ENV.DURATION || '2m' },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<300'],
    live_map_page_ms: ['p(95)<1000'],
    session_ms: ['p(95)<100'],
  },
};

export function setup() {
  if (!__ENV.EMAIL || !__ENV.PASSWORD) throw new Error('EMAIL and PASSWORD are required');
  const response = http.post(`${API}/api/v1/auth/login`, JSON.stringify({ email: __ENV.EMAIL, password: __ENV.PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } });
  check(response, { 'login succeeded': (r) => r.status === 200 });
  return { token: response.json('accessToken') };
}

export default function (data) {
  const params = { headers: { Authorization: `Bearer ${data.token}` } };
  let r = http.get(`${API}/api/v1/users/me`, params);
  session.add(r.timings.duration);
  check(r, { 'me 200': (x) => x.status === 200 });

  r = http.get(`${API}/api/v1/live-tracking/objects/page?limit=100`, params);
  liveMap.add(r.timings.duration);
  check(r, { 'live map 200': (x) => x.status === 200 });

  r = http.get(`${API}/api/v1/dashboard/snapshot`, params);
  dashboard.add(r.timings.duration);
  check(r, { 'dashboard 200': (x) => x.status === 200 });

  r = http.get(`${API}/api/v1/directory/history/devices?kind=vehicles&limit=20`, params);
  check(r, { 'directory 200': (x) => x.status === 200 });

  sleep(Number(__ENV.THINK_SECONDS || 5));
}
