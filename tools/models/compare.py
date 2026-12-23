# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["coremltools==9.0", "ai-edge-litert==2.5.0", "numpy==2.3.5"]
# ///
"""Compare the shipped Core ML models with the TFLite models the Android app runs, cell by cell.

Inputs are silence, noise, sines and every window of the demo song (plus any audio file passed on the
command line), cut the way ModelRunners cuts them. Prints the largest and mean absolute difference per
case, and how many cells land on the other side of the thresholds the post-processing uses
(note 0.3, onset 0.5, vocal score 0.2). Exits 1 when a limit below is exceeded. YAMNet's last layer is
int8 with a logit step of 0.347, so one step moves a score by up to 0.087; that is the limit there.

Usage:  uv run tools/models/compare.py [--write-fixtures] [AUDIO ...]
        --write-fixtures refreshes the TFLite outputs the RubatoModels Swift tests compare with.
Needs:  macOS (afconvert decodes the audio); run convert.py first.
"""

import argparse
import os
import subprocess
import sys
import tempfile
from pathlib import Path

import coremltools as ct
import numpy as np
from ai_edge_litert.interpreter import Interpreter

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "android/app/src/main/assets"
PACKAGE = ROOT / "ios/Packages/RubatoModels"
RESOURCES = PACKAGE / "Sources/RubatoModels/Resources"
FIXTURES = PACKAGE / "Tests/RubatoModelsTests/Fixtures"

PITCH_RATE, PITCH_WINDOW, PITCH_HOP, PITCH_LEAD = 22_050, 43_844, 36_164, 3_840
VOICE_RATE, VOICE_WINDOW = 16_000, 15_600
VOCAL_CLASSES = [24, 25, 29, 30, 31, 32, 249]
PITCH_OUTPUTS = {"note": ("Identity_1", 0.3), "onset": ("Identity_2", 0.5), "contour": ("Identity", None)}
PITCH_LIMIT = 1e-4
VOICE_LIMIT = 0.09
UNITS = {"cpuOnly": ct.ComputeUnit.CPU_ONLY, "all": ct.ComputeUnit.ALL}
FED: list[np.ndarray] = []


def predict(model: ct.models.CompiledMLModel, name: str, value: np.ndarray) -> dict[str, np.ndarray]:
    FED.append(value)
    return model.predict({name: value})


def decode(path: Path, rate: int) -> np.ndarray:
    with tempfile.TemporaryDirectory() as directory:
        raw = Path(directory) / "audio.wav"
        command = ["afconvert", "-f", "WAVE", "-d", f"LEF32@{rate}", "-c", "1", str(path), str(raw)]
        subprocess.run(command, check=True, timeout=120)
        data = raw.read_bytes()
    start = data.index(b"data") + 8
    size = int.from_bytes(data[start - 4 : start], "little")
    return np.frombuffer(data[start : start + size], dtype="<f4")


def windows(audio: np.ndarray, size: int, hop: int, lead: int = 0) -> list[np.ndarray]:
    padded = np.concatenate([np.zeros(lead, np.float32), audio, np.zeros(size, np.float32)])
    return [padded[i : i + size] for i in range(0, lead + len(audio), hop)]


def chirp(length: int) -> np.ndarray:
    """Integer arithmetic only, so Swift rebuilds the same samples: see Fixture.chirp."""
    i = np.arange(length, dtype=np.int64)
    return ((i * i // 64 % 65_536 - 32_768) / 65_536).astype(np.float32)


def cases(rate: int, size: int, hop: int, lead: int, files: list[Path]) -> dict[str, list[np.ndarray]]:
    rng = np.random.default_rng(1)
    t = np.arange(size) / rate
    result = {
        "silence": [np.zeros(size, np.float32)],
        "noise 0.5": [rng.uniform(-0.5, 0.5, size).astype(np.float32) for _ in range(8)],
        "noise 1e-5": [rng.uniform(-1e-5, 1e-5, size).astype(np.float32) for _ in range(4)],
        "sines": [(0.5 * np.sin(2 * np.pi * f * t)).astype(np.float32) for f in (55, 110, 220, 440, 880, 1760, 3520)],
        "chirp": [chirp(size)],
    }
    for path in files:
        result[path.name] = windows(decode(path, rate), size, hop, lead)
    return result


class PitchTFLite:
    def __init__(self):
        self.run = Interpreter(str(ASSETS / "models/nmp.tflite")).get_signature_runner("serving_default")

    def __call__(self, window: np.ndarray) -> dict[str, np.ndarray]:
        return {name: value[0] for name, value in self.run(input_2=window.reshape(1, -1, 1)).items()}


class VoiceTFLite:
    def __init__(self):
        self.interpreter = Interpreter(str(ASSETS / "models/yamnet.tflite"))
        self.interpreter.allocate_tensors()

    def __call__(self, window: np.ndarray) -> np.ndarray:
        self.interpreter.set_tensor(self.interpreter.get_input_details()[0]["index"], window)
        self.interpreter.invoke()
        return self.interpreter.get_tensor(self.interpreter.get_output_details()[0]["index"])[0]


def compare_pitch(files: list[Path]) -> bool:
    reference = PitchTFLite()
    ok = True
    models = {name: ct.models.CompiledMLModel(str(RESOURCES / "BasicPitch.mlmodelc"), unit) for name, unit in UNITS.items()}
    for case, inputs in cases(PITCH_RATE, PITCH_WINDOW, PITCH_HOP, PITCH_LEAD, files).items():
        expected = [reference(window) for window in inputs]
        for unit, model in models.items():
            actual = [predict(model, "input_2", window.reshape(1, -1, 1)) for window in inputs]
            for output, (feature, threshold) in PITCH_OUTPUTS.items():
                a = np.stack([e[output] for e in expected])
                b = np.stack([p[feature][0] for p in actual])
                worst = float(np.max(np.abs(a - b)))
                flips = "-" if threshold is None else int(np.sum((a >= threshold) != (b >= threshold)))
                ok &= worst <= PITCH_LIMIT
                print(
                    f"BasicPitch {unit:8} {case:14} {output:8} windows={len(inputs):<4} cells={a.size:<9} "
                    f"max={worst:.2e} mean={np.mean(np.abs(a - b)):.2e} flips={flips}"
                )
    return ok


def compare_voice(files: list[Path]) -> bool:
    reference = VoiceTFLite()
    ok = True
    models = {name: ct.models.CompiledMLModel(str(RESOURCES / "YAMNet.mlmodelc"), unit) for name, unit in UNITS.items()}
    for case, inputs in cases(VOICE_RATE, VOICE_WINDOW, VOICE_WINDOW, 0, files).items():
        a = np.stack([reference(window) for window in inputs])
        vocal_a = a[:, VOCAL_CLASSES].max(axis=1)
        for unit, model in models.items():
            b = np.stack([predict(model, "waveform", window)["scores"][0] for window in inputs])
            vocal_b = b[:, VOCAL_CLASSES].max(axis=1)
            difference = np.abs(a - b)
            flips = int(np.sum((vocal_a >= 0.2) != (vocal_b >= 0.2)))
            ok &= float(difference.max()) <= VOICE_LIMIT and flips == 0
            print(
                f"YAMNet     {unit:8} {case:14} scores   windows={len(inputs):<4} cells={a.size:<9} "
                f"max={difference.max():.2e} mean={difference.mean():.2e} differing={np.count_nonzero(difference)} "
                f"vocal max={vocal_a.max():.3f} vocal diff={np.abs(vocal_a - vocal_b).max():.2e} flips={flips}"
            )
    return ok


def write_fixtures() -> None:
    FIXTURES.mkdir(parents=True, exist_ok=True)
    pitch = PitchTFLite()(chirp(PITCH_WINDOW))
    for output in ("note", "onset"):
        (FIXTURES / f"chirp-{output}.f32").write_bytes(pitch[output].astype("<f4").tobytes())
    (FIXTURES / "chirp-scores.f32").write_bytes(VoiceTFLite()(chirp(VOICE_WINDOW)).astype("<f4").tobytes())


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write-fixtures", action="store_true")
    parser.add_argument("audio", nargs="*", type=Path)
    arguments = parser.parse_args()
    files = [ASSETS / "demo/demo-song.mp3", *arguments.audio]
    results = [compare_pitch(files), compare_voice(files)]
    if arguments.write_fixtures:
        write_fixtures()
    sys.stdout.flush()
    os._exit(0 if all(results) else 1)


if __name__ == "__main__":
    main()
