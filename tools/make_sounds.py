#!/usr/bin/env python3
"""Synthesises the game's sound effects into app/assets/sfx/*.wav (22050 Hz, 16-bit mono).

Every sound is made here from oscillators, noise and filters, in the spirit of the old 2007-2013 character
sounds (a button-like click on jumping, a swoosh while falling, a thud, a hit, looping minifig-like footsteps,
a short "uh" grunt on dying). They are only stand-ins: the app uses the player's own copies of the classic
sound files instead when they are put in BrickPlay/sounds/ on the phone (see Sfx.java). None of them is a copy of another game's recording.
Run: python3 tools/make_sounds.py
"""
import math
import os
import random
import struct
import wave

RATE = 22050
OUT = os.path.join(os.path.dirname(__file__), '..', 'app', 'assets', 'sfx')
random.seed(7)


def write(name, samples, gain=0.9):
    peak = max(1e-9, max(abs(s) for s in samples))
    k = gain / peak
    os.makedirs(OUT, exist_ok=True)
    with wave.open(os.path.join(OUT, name + '.wav'), 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b''.join(struct.pack('<h', int(max(-1, min(1, s * k)) * 32767)) for s in samples))


def n(sec):
    return int(sec * RATE)


def lowpass(x, cutoff):
    """One-pole low-pass; cutoff may be a function of the sample index."""
    out, y = [], 0.0
    for i, s in enumerate(x):
        c = cutoff(i) if callable(cutoff) else cutoff
        a = 1 - math.exp(-2 * math.pi * c / RATE)
        y += a * (s - y)
        out.append(y)
    return out


def bandpass(x, freq, q):
    """Two-pole resonator (constant peak gain); freq may be a function of the sample index."""
    out, y1, y2 = [], 0.0, 0.0
    for i, s in enumerate(x):
        f = freq(i) if callable(freq) else freq
        w = 2 * math.pi * f / RATE
        r = math.exp(-w / (2 * q))
        a1, a2 = 2 * r * math.cos(w), -r * r
        y = (1 - r) * s + a1 * y1 + a2 * y2
        y2, y1 = y1, y
        out.append(y)
    return out


def noise(count):
    return [random.uniform(-1, 1) for _ in range(count)]


def env(i, count, attack, decay_pow=2.0):
    t = i / count
    a = min(1.0, i / max(1, n(attack)))
    return a * (1 - t) ** decay_pow


# jump: a short hollow "pop", like pressing a plastic button
def jump():
    c = n(0.09)
    out = []
    ph = 0.0
    for i in range(c):
        t = i / RATE
        f = 520 + 900 * math.exp(-t * 60)
        ph += 2 * math.pi * f / RATE
        out.append(math.sin(ph) * math.exp(-t * 45) + (random.uniform(-1, 1) * math.exp(-t * 400) * 0.6))
    return lowpass(out, 5000)


# falling: a swoosh of air, rising then fading
def swoosh():
    c = n(0.55)
    x = noise(c)
    y = bandpass(x, lambda i: 500 + 2200 * math.sin(math.pi * i / c) ** 1.5, 2.2)
    return [s * math.sin(math.pi * i / c) ** 1.2 for i, s in enumerate(y)]


# landing: a soft thud
def land():
    c = n(0.14)
    out = []
    ph = 0.0
    nz = lowpass(noise(c), 900)
    for i in range(c):
        t = i / RATE
        ph += 2 * math.pi * (95 + 80 * math.exp(-t * 40)) / RATE
        out.append(math.sin(ph) * math.exp(-t * 30) + nz[i] * 3 * math.exp(-t * 60))
    return out


# a hard landing / hit: a duller, louder knock
def hit():
    c = n(0.2)
    out = []
    ph = 0.0
    nz = lowpass(noise(c), 1600)
    for i in range(c):
        t = i / RATE
        ph += 2 * math.pi * (70 + 140 * math.exp(-t * 30)) / RATE
        out.append(math.sin(ph) * math.exp(-t * 18) + nz[i] * 4 * math.exp(-t * 35))
    return out


# footstep: a tiny plastic tap (two slightly different ones alternate)
def step(pitch):
    c = n(0.05)
    nz = bandpass(noise(c), pitch, 3.0)
    out = []
    ph = 0.0
    for i in range(c):
        t = i / RATE
        ph += 2 * math.pi * (pitch * 0.32) / RATE
        out.append(nz[i] * math.exp(-t * 120) + 0.4 * math.sin(ph) * math.exp(-t * 90))
    return out


# running: minifig footsteps, made to loop (two taps per loop)
def run():
    c = n(0.56)
    out = [0.0] * c
    for start, pitch in ((0, 1500), (n(0.28), 1250)):
        tap = step(pitch)
        for i, v in enumerate(tap):
            if start + i < c:
                out[start + i] += v
    return out


# trampoline: a springy boing
def boing():
    c = n(0.42)
    out = []
    ph = 0.0
    for i in range(c):
        t = i / RATE
        f = 180 + 420 * (1 - math.exp(-t * 9)) + 25 * math.sin(2 * math.pi * 14 * t) * math.exp(-t * 4)
        ph += 2 * math.pi * f / RATE
        out.append((math.sin(ph) + 0.25 * math.sin(2 * ph)) * env(i, c, 0.005, 1.6))
    return out


# dying: a short synthetic "uh" grunt (a buzzing voice through vowel formants, pitch falling)
def die():
    c = n(0.42)
    src = []
    ph = 0.0
    for i in range(c):
        t = i / RATE
        f0 = 205 - 85 * (t / 0.42) ** 0.8
        ph += f0 / RATE
        saw = 2 * (ph - math.floor(ph)) - 1
        src.append(saw + random.uniform(-0.15, 0.15))
    voice = [0.0] * c
    for f, q, g in ((620, 6, 1.0), (1180, 9, 0.55), (2450, 12, 0.22)):
        b = bandpass(src, f, q)
        for i in range(c):
            voice[i] += b[i] * g
    out = []
    for i in range(c):
        t = i / RATE
        a = min(1.0, t / 0.025) * (1 - t / 0.42) ** 0.7
        out.append(voice[i] * a)
    return lowpass(out, 3800)


# a menu click
def click():
    c = n(0.03)
    out = []
    for i in range(c):
        t = i / RATE
        out.append(math.sin(2 * math.pi * 1800 * t) * math.exp(-t * 220) + random.uniform(-1, 1) * math.exp(-t * 700) * 0.5)
    return out


if __name__ == '__main__':
    write('jump', jump(), 0.7)
    write('swoosh', swoosh(), 0.55)
    write('land', land(), 0.75)
    write('hit', hit(), 0.85)
    write('run', run(), 0.4)
    write('die', die(), 0.9)
    write('click', click(), 0.5)
    print('wrote', sorted(os.listdir(OUT)))
