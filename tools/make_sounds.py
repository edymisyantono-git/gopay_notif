"""Synthesizes the opening sounds (earcons) into app/src/main/res/raw/*.wav.

Run: python tools/make_cekring.py   (stdlib only, deterministic; no downloads).

Sounds: cekring (cash register), koin (coins dropping), bel (desk bell), dingdong (two rising
tones), chime (do-mi-sol), gemerincing (coins + bell), marimba (two wooden knocks).
"""
import math
import pathlib
import random
import struct
import wave

SR = 44100
RAW = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/raw"


class Track:
    def __init__(self, seconds):
        self.buf = [0.0] * int(SR * seconds)

    def add(self, start, samples, gain=1.0):
        i0 = int(start * SR)
        for i, v in enumerate(samples):
            j = i0 + i
            if j >= len(self.buf):
                break
            self.buf[j] += gain * v
        return self

    def save(self, name, level=0.9):
        out = self.buf
        peak = max(abs(v) for v in out) or 1.0
        fade = int(0.04 * SR)
        for i in range(fade):
            out[-1 - i] *= i / fade
        data = b"".join(struct.pack("<h", int(32767 * level * v / peak)) for v in out)
        with wave.open(str(RAW / f"{name}.wav"), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes(data)
        print(f"{name}.wav  {len(out) / SR:.2f} s")


def tone(partials, dur, attack=0.002):
    """partials: (freq Hz, amplitude, decay time constant s)."""
    s = []
    for i in range(int(dur * SR)):
        t = i / SR
        a = min(1.0, t / attack)
        s.append(a * sum(amp * math.sin(2 * math.pi * f * t) * math.exp(-t / d) for f, amp, d in partials))
    return s


def noise_burst(dur, decay, smooth, seed):
    rnd = random.Random(seed)
    s, lp = [], 0.0
    for i in range(int(dur * SR)):
        lp += smooth * (rnd.uniform(-1, 1) - lp)
        s.append(lp * math.exp(-(i / SR) / decay))
    return s


# --- building blocks -------------------------------------------------------------------------

def drawer_click():
    thump = [0.35 * math.sin(2 * math.pi * 180 * i / SR) * math.exp(-(i / SR) / 0.02) for i in range(int(0.05 * SR))]
    return [0.55 * a + b for a, b in zip(noise_burst(0.05, 0.012, 0.35, 7), thump)]


def register_bell(dur):
    return tone([(2637, 1.0, 0.45), (3951, 0.6, 0.35), (5274, 0.45, 0.25), (6645, 0.3, 0.18), (8372, 0.18, 0.12)], dur)


def desk_bell(dur):
    f = 2093  # C7, ratios of a small struck bell
    return tone([(f, 1.0, 0.9), (f * 2.76, 0.5, 0.45), (f * 5.40, 0.25, 0.25), (f * 8.93, 0.12, 0.12)], dur, attack=0.001)


def coin_hit(base, seed):
    rnd = random.Random(seed)
    parts = [(base * r * rnd.uniform(0.98, 1.02), a, d) for r, a, d in
             [(1.0, 1.0, 0.09), (1.47, 0.7, 0.07), (2.09, 0.5, 0.05), (2.56, 0.35, 0.04)]]
    hit = tone(parts, 0.18, attack=0.0005)
    tick = noise_burst(0.01, 0.002, 0.8, seed)
    return [h + (0.4 * tick[i] if i < len(tick) else 0) for i, h in enumerate(hit)]


def bouncing_coin(track, start, base, seed, gain=1.0):
    """A coin landing on a table: hits with shrinking gaps and amplitude."""
    t, gap, amp = start, 0.11, 1.0
    for k in range(6):
        track.add(t, coin_hit(base, seed * 10 + k), gain * amp)
        t += gap
        gap *= 0.62
        amp *= 0.6


def glock(f, dur):
    return tone([(f, 1.0, 0.7), (f * 2.0, 0.15, 0.2), (f * 4.0, 0.25, 0.08)], dur)


def soft_bell(f, dur):
    return tone([(f, 1.0, 0.8), (f * 2.0, 0.3, 0.35), (f * 3.0, 0.1, 0.15)], dur, attack=0.004)


def marimba(f, dur):
    knock = noise_burst(0.015, 0.003, 0.25, int(f))
    body = tone([(f, 1.0, 0.3), (f * 4.0, 0.35, 0.06), (f * 9.2, 0.1, 0.02)], dur, attack=0.001)
    return [b + (0.3 * knock[i] if i < len(knock) else 0) for i, b in enumerate(body)]


# --- the sounds ------------------------------------------------------------------------------

def main():
    RAW.mkdir(parents=True, exist_ok=True)

    t = Track(1.0)
    t.add(0.0, drawer_click()).add(0.07, register_bell(0.9), 0.38).add(0.13, register_bell(0.8), 0.22)
    t.save("cekring")

    t = Track(0.9)
    bouncing_coin(t, 0.00, 3900, 1)
    bouncing_coin(t, 0.09, 4700, 2, 0.8)
    bouncing_coin(t, 0.20, 3400, 3, 0.7)
    t.save("koin")

    t = Track(1.3)
    t.add(0.0, noise_burst(0.006, 0.0015, 0.9, 5), 0.3).add(0.0, desk_bell(1.3))
    t.save("bel")

    t = Track(1.2)
    t.add(0.0, soft_bell(659.3, 1.2)).add(0.32, soft_bell(880.0, 0.88))  # E5 -> A5
    t.save("dingdong")

    t = Track(1.2)
    t.add(0.00, glock(1046.5, 1.2), 0.8).add(0.11, glock(1318.5, 1.1), 0.8).add(0.22, glock(1568.0, 0.98))
    t.save("chime")

    t = Track(1.5)
    bouncing_coin(t, 0.00, 3900, 11)
    bouncing_coin(t, 0.06, 4700, 12, 0.8)
    bouncing_coin(t, 0.13, 3400, 13, 0.7)
    bouncing_coin(t, 0.22, 4200, 14, 0.6)
    t.add(0.30, desk_bell(1.2), 0.9)
    t.save("gemerincing")

    t = Track(0.9)
    t.add(0.0, marimba(392.0, 0.9)).add(0.16, marimba(523.3, 0.74))  # G4 -> C5
    t.save("marimba")


if __name__ == "__main__":
    main()
