"""Makes the app's sounds from scratch: short wooden knocks built from a tap of noise and a few
ringing modes that die away fast, the way a weighted piece sounds on a wooden board.
Original recordings of no other site are used. Run: python tools/sounds/make.py"""
import wave
from pathlib import Path
import numpy as np

SR = 44100
OUT = Path(__file__).resolve().parents[2] / "app/src/main/res/raw"
rng = np.random.default_rng(64)


def knock(body=540.0, bright=1.0, decay=1.0, hit=1.0, length=.16):
    """Modes of a small felted piece on a board: a low body, wood modes, and a click on contact. Pitched so
    that a phone speaker, which plays little below 400 Hz, still carries the body of the sound."""
    t = np.arange(int(SR * length)) / SR
    y = np.zeros_like(t)
    for f, a, tau in ((body * .52, .55, .030), (body, 1.0, .024), (body * 2.31, .62 * bright, .013), (body * 4.05, .34 * bright, .0075), (body * 7.3, .16 * bright, .004)):
        y += a * np.exp(-t / (tau * decay)) * np.sin(2 * np.pi * f * (1 + .012 * np.exp(-t / .006)) * t + rng.uniform(0, .6))
    n = rng.standard_normal(len(t)) * np.exp(-t / .0016)
    n = np.convolve(n, np.hanning(9) / np.hanning(9).sum(), "same")
    return (y + 1.5 * hit * bright * n) * np.minimum(1, t / .0006)


def note(f, length, tau, a=1.0):
    t = np.arange(int(SR * length)) / SR
    return a * np.exp(-t / tau) * (np.sin(2 * np.pi * f * t) + .28 * np.sin(4 * np.pi * f * t) * np.exp(-t / (tau * .5)) + .09 * np.sin(6 * np.pi * f * t)) * np.minimum(1, t / .003)


def mix(*parts):
    end = max(int(at * SR) + len(y) for at, y in parts); out = np.zeros(end)
    for at, y in parts:
        i = int(at * SR); out[i:i + len(y)] += y
    return out


def save(name, y, peak):
    y = y / np.abs(y).max() * peak; f = int(.006 * SR); y[-f:] *= np.linspace(1, 0, f)
    with wave.open(str(OUT / f"{name}.wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes((y * 32767).astype("<i2").tobytes())


OUT.mkdir(parents=True, exist_ok=True)
save("move", knock(540, 1.25), .66)
save("capture", mix((0, .75 * knock(800, 1.9, .7, 1.5)), (.030, knock(500, 1.5, 1.1))), .80)
save("castle", mix((0, knock(560, 1.25)), (.115, .9 * knock(470, 1.2))), .64)
save("check", mix((0, knock(580, 1.4)), (.012, note(1318.5, .26, .055, .42))), .70)
save("promote", mix((0, knock(560, 1.2)), (.05, note(784, .30, .09, .4)), (.13, note(1174.7, .38, .12, .45))), .66)
save("end", mix((0, knock(430, 1.1, 1.3)), (.06, note(392, .7, .22, .45)), (.06, note(493.9, .7, .22, .32)), (.06, note(587.3, .7, .22, .32))), .62)
save("right", mix((0, note(659.3, .22, .07, .6)), (.085, note(987.8, .36, .11, .7))), .46)
save("wrong", mix((0, note(349.2, .20, .07, .8)), (.10, note(277.2, .30, .09, .8))), .50)
