# Recorder simulator sample

`recorder-simulator.h264` is an original two-second test pattern, with no customer imagery or audio.
It contains ten real H.264 Baseline frames at 176×144 and five frames per second, with access-unit
delimiters, no B-frames, and repeated SPS/PPS at each keyframe. It is used for transport and evidence
checks; it does not prove a physical recorder's camera, microphone or latency.

Generated locally with:

```sh
ffmpeg -f lavfi -i testsrc2=size=176x144:rate=5 -t 2 -an -c:v libx264 \
  -profile:v baseline -level 1.0 -pix_fmt yuv420p -g 5 -keyint_min 5 -bf 0 \
  -x264-params repeat-headers=1:aud=1 -f h264 recorder-simulator.h264
```
