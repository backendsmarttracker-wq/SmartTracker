export type CabinState = { state: string; remaining: number; receivedBytes: number; talkBytes: number; message?: string };
type Remote = { id: string; state: string; expiresAt: string; reason: string | null; receivedBytes: number; talkBytes: number };
/** One explicit operator session. Cleanup closes its microphone, socket, audio graph and server admission. */
export class CabinAudioSession {
  private context?: AudioContext; private gain?: GainNode; private socket?: WebSocket; private microphone?: MediaStream; private capture?: AudioWorkletNode; private source?: MediaStreamAudioSourceNode;
  private lastAudio = 0; private sources = new Set<AudioBufferSourceNode>();
  private session?: string; private closed = false; private held = false; private nextPlay = 0; private timer?: ReturnType<typeof setInterval>; private received = 0; private sent = 0;
  private update: (value: CabinState) => void; private error: (message: string) => void;
  constructor(update: (value: CabinState) => void, error: (message: string) => void) { this.update = update; this.error = error; }
  private async json<T>(url: string, init: RequestInit = {}): Promise<T> { const response = await fetch(url, { cache: "no-store", ...init, headers: { "content-type": "application/json", ...init.headers }, signal: AbortSignal.timeout(15000) }); const body = await response.json().catch(() => null); if (!response.ok) throw new Error(body?.message || "Cabin audio request failed"); return body as T; }
  private async revoke(id: string) { try { await fetch(`/api/video/cabin/sessions/${id}`, { method: "DELETE", keepalive: true, signal: AbortSignal.timeout(10000) }); } catch { /* The server enforces the absolute session expiry independently. */ } }
  async start(deviceId: string, channel: number, seconds: number, talk: boolean) {
    const id = crypto.randomUUID(); this.session = id;
    try {
      this.context = new AudioContext(); await this.context.resume(); if (this.closed) return;
      this.gain = this.context.createGain(); this.gain.connect(this.context.destination);
      const session = await this.json<Remote>("/api/video/cabin/sessions", { method: "POST", body: JSON.stringify({ requestId: id, deviceId, channel, mode: talk ? "TALK" : "LISTEN", seconds }) });
      if (this.closed) { await this.revoke(id); return; }
      const grant = await this.json<{ ticket: string; path: string }>(`/api/video/cabin/sessions/${id}/ticket`, { method: "POST" });
      if (this.closed) { await this.revoke(id); return; } if (grant.path !== "/ws/video-cabin") throw new Error("Invalid private audio endpoint");
      const socket = new WebSocket(`${location.protocol === "https:" ? "wss:" : "ws:"}//${location.host}${grant.path}`); this.socket = socket; socket.binaryType = "arraybuffer";
      socket.onopen = () => { if (this.closed) socket.close(); else socket.send(JSON.stringify({ ticket: grant.ticket })); };
      socket.onmessage = event => { if (this.closed) return; if (typeof event.data === "string") { this.update({ state: "CONNECTING", remaining: Math.max(0, Math.ceil((Date.parse(session.expiresAt) - Date.now()) / 1000)), receivedBytes: this.received, talkBytes: this.sent, message: "Private connection ready; waiting for recorder audio." }); return; } if (event.data instanceof ArrayBuffer) { this.lastAudio = Date.now(); this.play(event.data); this.received += event.data.byteLength; this.update({ state: "LISTENING", remaining: Math.max(0, Math.ceil((Date.parse(session.expiresAt) - Date.now()) / 1000)), receivedBytes: this.received, talkBytes: this.sent }); } };
      socket.onerror = () => { if (!this.closed) this.fail("The private audio connection failed. Check the camera connection, then start a new session."); };
      socket.onclose = () => { if (!this.closed) void this.json<Remote>(`/api/video/cabin/sessions/${id}`).then(status => { if (!this.closed && status.state === "FAILED") this.error(status.reason || "The recorder did not provide usable cabin audio."); }).catch(() => {}).finally(() => this.stop()); };
      this.timer = setInterval(() => { if (this.closed) return; const remaining = Math.max(0, Math.ceil((Date.parse(session.expiresAt) - Date.now()) / 1000)); this.update({ state: Date.now() - this.lastAudio < 3000 ? "LISTENING" : "CONNECTING", remaining, receivedBytes: this.received, talkBytes: this.sent }); if (!remaining) this.stop(); }, 1000);
      if (talk) await this.attachMicrophone();
    } catch (cause) { if (!this.closed) this.fail(cause instanceof Error ? cause.message : "Cabin audio could not start"); await this.revoke(id); }
  }
  private play(bytes: ArrayBuffer) { const context = this.context; if (!context || context.state === "closed" || bytes.byteLength % 2) return; const samples = bytes.byteLength / 2; const buffer = context.createBuffer(1, samples, 8000); const output = buffer.getChannelData(0); const pcm = new DataView(bytes); for (let n = 0; n < samples; n++) output[n] = pcm.getInt16(n * 2, true) / 32768; const source = context.createBufferSource(); source.buffer = buffer; source.connect(this.gain!); if (this.nextPlay > context.currentTime + .5) { for (const pending of this.sources) { try { pending.stop(); } catch {} pending.disconnect(); } this.sources.clear(); this.nextPlay = context.currentTime; } this.sources.add(source); source.onended = () => { this.sources.delete(source); source.disconnect(); }; const at = Math.max(context.currentTime + .02, this.nextPlay); source.start(at); this.nextPlay = at + buffer.duration; }
  private async attachMicrophone() {
    const context = this.context; if (!context || !navigator.mediaDevices?.getUserMedia || !context.audioWorklet) throw new Error("This browser needs secure microphone access and AudioWorklet for talkback.");
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }, video: false });
    if (this.closed) { stream.getTracks().forEach(track => track.stop()); return; } this.microphone = stream; await context.audioWorklet.addModule("/cabin-audio-worklet.js"); if (this.closed) return;
    this.capture = new AudioWorkletNode(context, "cabin-pcm-capture"); this.source = context.createMediaStreamSource(stream); this.source.connect(this.capture); this.capture.connect(context.destination);
    this.capture.port.onmessage = event => { const socket = this.socket; if (!this.closed && this.held && Date.now() - this.lastAudio < 3000 && socket?.readyState === WebSocket.OPEN && event.data instanceof ArrayBuffer && socket.bufferedAmount < 32768) { socket.send(event.data); this.sent += event.data.byteLength; } };
  }
  pushToTalk(held: boolean) { this.held = held; }
  volume(value: number) { if (this.gain && Number.isFinite(value)) this.gain.gain.value = Math.max(0, Math.min(1, value)); }
  private fail(message: string) { this.error(message); this.stop(); }
  stop(notify = true) { if (this.closed) return; this.closed = true; this.held = false; for (const source of this.sources) { try { source.stop(); } catch {} source.disconnect(); } this.sources.clear(); if (this.timer) clearInterval(this.timer); this.microphone?.getTracks().forEach(track => track.stop()); this.source?.disconnect(); this.capture?.disconnect(); if (this.capture) this.capture.port.onmessage = null; if (this.socket && this.socket.readyState < WebSocket.CLOSING) this.socket.close(); this.gain?.disconnect(); void this.context?.close().catch(() => {}); if (this.session) void this.revoke(this.session); if (notify) this.update({ state: "ENDED", remaining: 0, receivedBytes: this.received, talkBytes: this.sent }); }
}
