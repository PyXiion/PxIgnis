#!/usr/bin/env python3
"""Record a Linux X11 region; external companion to PxDev, no bridge changes."""

import argparse
import array
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile


def call(args, timeout):
    result = subprocess.run(args, capture_output=True, timeout=timeout, check=False)
    if result.returncode:
        raise RuntimeError(result.stderr.decode(errors="replace").strip()[-2000:])
    return result.stdout


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--display", default=os.environ.get("DISPLAY"))
    p.add_argument("--region", required=True, help="WIDTHxHEIGHT+X,Y, e.g. 1280x720+0,0")
    p.add_argument("--fps", type=int, default=25)
    p.add_argument("--audio-source", help="explicit PulseAudio monitor/source; default video-only")
    p.add_argument("--require-audio-signal", action="store_true",
                   help="fail preflight if the requested source is silent during its 0.75 s probe")
    p.add_argument("--preflight", action="store_true")
    p.add_argument("--seconds", type=int, default=20)
    p.add_argument("--output", type=Path)
    a = p.parse_args()
    phase = "preflight"
    try:
        if not a.display or not re.fullmatch(r"(?:[A-Za-z0-9_.-]+)?:[0-9]+(?:\.[0-9]+)?", a.display):
            raise ValueError("expected an X11 DISPLAY such as :99 or 127.0.0.1:99.0")
        m = re.fullmatch(r"([1-9]\d*)x([1-9]\d*)\+(\d+),(\d+)", a.region)
        if not m:
            raise ValueError("invalid capture region")
        w, h, x, y = map(int, m.groups())
        if w % 2 or h % 2 or w > 3840 or h > 2160:
            raise ValueError("region dimensions must be even and at most 3840×2160")
        if not 1 <= a.fps <= 60 or not 1 <= a.seconds <= 600:
            raise ValueError("fps must be 1–60 and seconds must be 1–600")
        if a.require_audio_signal and not a.audio_source:
            raise ValueError("--require-audio-signal requires --audio-source")
        if not a.preflight and (not a.output or a.output.suffix.lower() != ".mp4"):
            raise ValueError("--output FILE.mp4 is required unless using --preflight")
        if not shutil.which("ffmpeg") or not shutil.which("ffprobe"):
            raise RuntimeError("ffmpeg and ffprobe are required")
        base = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin"]
        video = ["-f", "x11grab", "-draw_mouse", "0", "-framerate", str(a.fps),
                 "-video_size", f"{w}x{h}", "-i", f"{a.display}+{x},{y}"]
        # Check actual frames and encoder, not merely tool availability.
        call(base + video + ["-frames:v", "1", "-pix_fmt", "yuv420p", "-c:v", "libx264",
                             "-threads", "2", "-f", "null", "-"], 8)
        audio = {"requested": False}
        if a.audio_source:
            audio_input = ["-f", "pulse", "-i", a.audio_source]
            raw = call(base + audio_input + ["-t", "0.75", "-ar", "48000", "-ac", "1", "-f", "s16le", "-"], 8)
            samples = array.array("h", raw)
            if sys.byteorder != "little":
                samples.byteswap()
            peak = max((abs(s) for s in samples), default=0)
            if not samples or (a.require_audio_signal and peak <= 2):
                raise RuntimeError(f"requested audio source produced no signal (peak {peak})")
            audio = {"requested":True,"source":a.audio_source,"preflight_peak":peak}
        if a.preflight:
            print(json.dumps({"ok":True,"status":"preflight_ok","display":a.display,"region":a.region,"audio":audio}))
            return 0
        phase = "recording"
        dest = a.output.expanduser().resolve()
        if dest.exists():
            raise ValueError("output already exists")
        with tempfile.TemporaryDirectory(prefix=".pxdev-record-", dir=dest.parent) as d:
            tmp = Path(d) / "capture.mp4"
            command = base + video
            if a.audio_source:
                command += audio_input + ["-map", "0:v", "-map", "1:a", "-c:a", "aac", "-b:a", "112k"]
            else:
                command += ["-map", "0:v", "-an"]
            call(command + ["-t", str(a.seconds), "-c:v", "libx264", "-preset", "veryfast",
                            "-pix_fmt", "yuv420p", "-threads", "3", "-crf", "22", "-movflags",
                            "+faststart", str(tmp)], a.seconds + 25)
            result = json.loads(call(["ffprobe","-v","error","-show_entries",
                "stream=codec_type,codec_name,width,height:format=duration,size","-of","json",str(tmp)],8))
            types = {stream["codec_type"] for stream in result["streams"]}
            if types != ({"video","audio"} if a.audio_source else {"video"}):
                raise RuntimeError(f"unexpected tracks: {types}")
            if float(result["format"]["duration"]) < a.seconds - 0.25:
                raise RuntimeError("incomplete recording")
            os.link(tmp, dest)  # same directory/filesystem; atomic and never clobbers
        print(json.dumps({"ok":True,"status":"recorded","path":str(dest),"region":a.region,
                          "display":a.display,"fps":a.fps,"audio":audio,**result}))
        return 0
    except (OSError, subprocess.SubprocessError, RuntimeError, ValueError) as e:
        print(json.dumps({"ok":False,"status":phase+"_failed","error":str(e)}))
        return 1


if __name__ == "__main__":
    sys.exit(main())
