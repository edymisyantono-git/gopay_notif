"""Turns the raw recordings in tools/voice_src/*.wav (from make_voice.ps1) into app clips
app/src/main/res/raw/v_<token>.wav: mono 16-bit 22050 Hz, leading/trailing silence trimmed,
peak-normalised, with tiny fades so joined words don't click. Stdlib only.

Run: python -I tools/make_voice.py
"""
import array
import pathlib
import wave

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "tools" / "voice_src"
RAW = ROOT / "app" / "src" / "main" / "res" / "raw"
RATE = 22050


def read(path):
    with wave.open(str(path), "rb") as w:
        ch, width, rate, n = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
        assert width == 2, f"{path.name}: expected 16-bit"
        s = array.array("h", w.readframes(n))
    if ch > 1:
        s = array.array("h", (sum(s[i:i + ch]) // ch for i in range(0, len(s), ch)))
    return s, rate


def resample(s, src, dst):
    if src == dst:
        return list(s)
    n = int(len(s) * dst / src)
    out = []
    for i in range(n):
        x = i * src / dst
        j = int(x)
        f = x - j
        a = s[j]
        b = s[j + 1] if j + 1 < len(s) else a
        out.append(a + (b - a) * f)
    return out


def trim(s, rate, thresh=0.02, pad_ms=25):
    peak = max(1, max(abs(v) for v in s))
    level = thresh * peak
    win = int(rate * 0.01)
    starts = [i for i in range(0, len(s), win) if max(abs(v) for v in s[i:i + win]) > level]
    if not starts:
        return s
    pad = int(rate * pad_ms / 1000)
    a = max(0, starts[0] - pad)
    b = min(len(s), starts[-1] + win + pad)
    return s[a:b]


def finish(s, rate, fade_ms=8, level=0.85):
    peak = max(1, max(abs(v) for v in s))
    g = level * 32767 / peak
    out = [v * g for v in s]
    f = int(rate * fade_ms / 1000)
    for i in range(min(f, len(out))):
        out[i] *= i / f
        out[-1 - i] *= i / f
    return array.array("h", (int(max(-32768, min(32767, v))) for v in out))


def main():
    files = sorted(SRC.glob("*.wav"))
    assert files, f"no recordings in {SRC}; run tools/make_voice.ps1 first"
    for p in files:
        s, rate = read(p)
        s = trim(resample(s, rate, RATE), RATE)
        clip = finish(s, RATE)
        dst = RAW / f"v_{p.stem}.wav"
        with wave.open(str(dst), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(clip.tobytes())
        print(f"{dst.name}  {len(clip) / RATE:.2f} s")


if __name__ == "__main__":
    main()
