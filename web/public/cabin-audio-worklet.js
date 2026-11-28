/* global AudioWorkletProcessor, registerProcessor, sampleRate */
class CabinPcmCapture extends AudioWorkletProcessor {
  constructor() { super(); this.phase = 0; this.sum = 0; this.count = 0; this.samples = new Int16Array(640); this.used = 0; }
  process(inputs, outputs) {
    for (const channel of outputs[0] || []) channel.fill(0);
    const input = inputs[0]?.[0]; if (!input) return true;
    for (const value of input) {
      this.sum += value; this.count++; this.phase += 8000;
      if (this.phase >= sampleRate) {
        const sample = Math.max(-1, Math.min(1, this.sum / this.count)); this.samples[this.used++] = Math.round(sample * (sample < 0 ? 32768 : 32767)); this.phase -= sampleRate; this.sum = 0; this.count = 0;
        if (this.used === this.samples.length) { this.port.postMessage(this.samples.buffer, [this.samples.buffer]); this.samples = new Int16Array(640); this.used = 0; }
      }
    }
    return true;
  }
}
registerProcessor("cabin-pcm-capture", CabinPcmCapture);
