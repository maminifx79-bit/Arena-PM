"""Render the original, short mono notification tones (no network or samples)."""
import math
import struct
import wave
from pathlib import Path

SCORE = {
    'dawn': (0.19, [72, 76, 79]), 'rain': (0.12, [86, 79, 83, 76]),
    'pearl': (0.24, [81, 88]), 'cedar': (0.18, [60, 67, 72, 76]),
    'bell': (0.32, [76, 76]), 'wave': (0.14, [67, 72, 76, 72, 67]),
    'star': (0.16, [84, 91, 88]), 'pulse': (0.11, [74, 74, 0, 81, 81]),
    'breeze': (0.22, [71, 74, 78, 83]), 'glass': (0.28, [88]),
    'piano': (0.25, [64, 71, 76]), 'spring': (0.14, [77, 81, 84, 89]),
    'signal': (0.16, [83, 71, 83, 71]), 'moon': (0.29, [79, 74, 71]),
    'chord': (0.055, [67, 71, 74, 79]), 'flight': (0.18, [69, 76, 81, 88]),
}


def render(name, step, notes):
    path = Path('android/app/src/main/res/raw')
    path.mkdir(exist_ok=True)
    rate = 22050
    samples = [0.] * int(rate * (len(notes) * step + .8))
    for i, midi in enumerate(notes):
        if not midi:
            continue
        hz = 440 * 2 ** ((midi - 69) / 12)
        for j in range(int(.8 * rate)):
            t = j / rate
            x = t * 2 * math.pi * hz
            envelope = min(1, t * 100) * math.exp(-6 * t) * min(1, (.8-t)*50)
            samples[int(i * rate * step)+j] += envelope * (math.sin(x) + .26 * math.sin(2.01*x) + .08 * math.sin(3*x))
    scale = 24500 / max(map(abs, samples))
    with wave.open(str(path / f'pm_{name}.wav'), 'wb') as out:
        out.setparams((1, 2, rate, 0, 'NONE', ''))
        out.writeframes(b''.join(struct.pack('<h', round(s * scale)) for s in samples))


if __name__ == '__main__':
    for key, (duration, sequence) in SCORE.items():
        render(key, duration, sequence)
