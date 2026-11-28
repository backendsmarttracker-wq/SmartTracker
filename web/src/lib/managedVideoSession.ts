export type ManagedVideoView = {
  id: string; streamId: string; deviceId: string; channel: number; quality: "SD" | "HD";
  state: "QUEUED" | "STARTING" | "PLAYING" | "PAUSED" | "COMPLETED" | "RECOVERING" | "FAILED" | "STOPPED";
  error: string | null; token: string; expiresAt: string;
};

/** Serialize starts/stops so a delayed close cannot terminate a replacement viewer. */
export class ManagedVideoSession {
  private tail: Promise<void> = Promise.resolve();
  private readonly request: (url: string, init: RequestInit) => Promise<Response>;
  constructor(request: (url: string, init: RequestInit) => Promise<Response> = (url, init) => fetch(url, init)) { this.request = request; }
  open(deviceId: string, channel: number, quality: "SD" | "HD", update: (view: ManagedVideoView) => void, error: (cause: Error) => void, recordingId?: string): () => void {
    let closed = false, viewer: string | undefined, timer: ReturnType<typeof setTimeout> | undefined;
    const close = () => {
      if (closed) return; closed = true; if (timer) clearTimeout(timer);
      this.enqueue(async () => { if (viewer) await this.request(`/api/video/live/${encodeURIComponent(viewer)}`, { method: "DELETE", keepalive: true, signal: AbortSignal.timeout(10000) }); });
    };
    const accept = async (response: Response): Promise<ManagedVideoView> => {
      const body = await response.json().catch(() => null);
      if (!response.ok) throw new Error(body?.message || "Live video is unavailable. Check the camera connection and retry.");
      if (!body?.id || !body?.token && body?.state !== "COMPLETED") throw new Error("The video service returned an invalid viewing session.");
      return body as ManagedVideoView;
    };
    const heartbeat = async () => {
      if (closed || !viewer) return;
      try {
        const view = await accept(await this.request(`/api/video/live/${encodeURIComponent(viewer)}/heartbeat`, { method: "POST", signal: AbortSignal.timeout(10000) }));
        if (closed) return; update(view);
        if (view.state === "COMPLETED") { close(); return; }
        if (view.state === "FAILED" || view.state === "STOPPED") { error(new Error(view.error || "The live stream ended. Retry when the camera is ready.")); close(); return; }
        timer = setTimeout(() => { void heartbeat(); }, ["PLAYING", "PAUSED"].includes(view.state) ? 15000 : 2000);
      } catch (cause) { if (!closed) { error(cause instanceof Error ? cause : new Error("Live video disconnected")); close(); } }
    };
    this.enqueue(async () => {
      if (closed) return;
      try {
        let response: Response | undefined;
        for (let attempt = 0; attempt < 13 && !closed; attempt++) { response = await this.request(recordingId ? "/api/video/playback" : "/api/video/live", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(recordingId ? { deviceId, resourceId: recordingId, quality } : { deviceId, channel, quality }), signal: AbortSignal.timeout(10000) }); if (response.status !== 409 || attempt === 12) break; await new Promise(resolve => setTimeout(resolve, 500)); }
        if (!response || closed && response.status === 409) return;
        const view = await accept(response);
        viewer = view.id;
        if (!closed) { update(view); timer = setTimeout(() => { void heartbeat(); }, 2000); }
      } catch (cause) { if (!closed) error(cause instanceof Error ? cause : new Error("Could not start live video")); }
    });
    return close;
  }
  private enqueue(operation: () => Promise<void>) { this.tail = this.tail.then(operation, operation).catch(() => undefined); }
}
