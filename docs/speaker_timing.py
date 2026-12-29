"""Create a two-click test file or measure five synchronized mono microphone tracks."""

import argparse
import array
import struct
import sys
import wave

RATE = 48000
INTERVAL = 180


def fixture(path):
    with open(path, "xb") as stream, wave.open(stream, "wb") as out:
        out.setparams((1, 2, RATE, 0, "NONE", "PCM"))
        click = struct.pack("<8h", 12000, 12000, 12000, 12000, -12000, -12000, -12000, -12000)
        out.writeframes(bytes(RATE // 2))
        out.writeframes(click)
        out.writeframes(bytes(2 * RATE * INTERVAL - len(click)))
        out.writeframes(click)
        out.writeframes(bytes(RATE))


def onset(recording, start, seconds):
    recording.setpos(start)
    samples = array.array("h", recording.readframes(seconds * RATE))
    if sys.byteorder == "big":
        samples.byteswap()
    peak = max(map(abs, samples), default=0)
    if peak < 500 or peak >= 32767:
        raise ValueError("Missing, too quiet or clipped click")
    hits = [i for i, sample in enumerate(samples) if abs(sample) > peak * 0.5]
    if hits[-1] - hits[0] > RATE // 10:
        raise ValueError("Ambiguous click. Inspect the recording for noise or echoes")
    return start + hits[0]


def measure(path):
    with wave.open(path, "rb") as recording:
        if (recording.getnchannels(), recording.getsampwidth(), recording.getframerate()) != (1, 2, RATE):
            raise ValueError(f"{path} needs 48 kHz mono 16-bit PCM")
        first = onset(recording, 0, 6)
        last = onset(recording, first + (INTERVAL - 1) * RATE, 2)
        return first, last


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--create", metavar="CLICKS.wav")
    group.add_argument("--measure", nargs=5, metavar="PHONE.wav")
    args = parser.parse_args()
    if args.create:
        fixture(args.create)
        return
    results = [measure(path) for path in args.measure]
    failed = False
    for label, times in zip(("Start", "After 3 minutes"), zip(*results)):
        offsets = [(t - min(times)) * 1000 / RATE for t in times]
        print(f"{label} · spread {max(offsets):.2f} ms · offsets in input order",
              " ".join(f"{value:.2f}" for value in offsets))
        failed |= max(offsets) >= 10
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
