const REVIEWED_PUBLIC_VARIABLES = new Set([
  'NEXT_PUBLIC_API_BASE_URL',
  'NEXT_PUBLIC_MAPBOX_TOKEN',
  'NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED',
  'NEXT_PUBLIC_ENV',
]);

/** Public values are compiled into browser JavaScript. New names require explicit review. */
export function validatePublicEnvironment(environment: Record<string, string | undefined>) {
  for (const name of Object.keys(environment)) {
    if (name.startsWith('NEXT_PUBLIC_') && !REVIEWED_PUBLIC_VARIABLES.has(name)) {
      throw new Error(`An unreviewed public variable is configured: ${name}`);
    }
  }
  const api = environment.NEXT_PUBLIC_API_BASE_URL;
  if (api) {
    let valid = false;
    try {
      const url = new URL(api);
      const loopback = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
      valid = !url.username && !url.password && !url.search && !url.hash && url.origin === api
        && (url.protocol === 'https:' || (url.protocol === 'http:' && loopback));
    } catch { /* The diagnostic deliberately omits the configured value. */ }
    if (!valid) throw new Error('NEXT_PUBLIC_API_BASE_URL must be an HTTPS origin without credentials; loopback HTTP is allowed for local tests');
  }
  const token = environment.NEXT_PUBLIC_MAPBOX_TOKEN;
  if (token && !/^pk\.[A-Za-z0-9_.-]+$/.test(token)) {
    throw new Error('NEXT_PUBLIC_MAPBOX_TOKEN must be a browser-scoped public token');
  }
  const websocket = environment.NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED;
  if (websocket !== undefined && !['true', 'false', ''].includes(websocket)) {
    throw new Error('NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED must be true or false');
  }
  const label = environment.NEXT_PUBLIC_ENV;
  if (label && !['development', 'production', 'test', 'local', 'local-preview', 'dev', 'prod'].includes(label)) {
    throw new Error('NEXT_PUBLIC_ENV must be a non-secret environment label');
  }
}
