# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["coremltools==9.0", "ai-edge-litert==2.5.0", "numpy==2.3.5"]
# ///
"""Build the Core ML models that ios/Packages/RubatoModels ships.

BasicPitch: the nmp.mlpackage inside the official basic-pitch 0.4.0 wheel (downloaded, SHA-256 checked),
with one patch: the converter turned TensorFlow's div_no_nan into a plain division, so an all-zero window
divided 0 by 0. The divisor now goes through maximum(x, 1e-12).

YAMNet: rebuilt with the MIL builder from android/app/src/main/assets/models/yamnet.tflite. The int8
layers keep their integer weights, stored as float32 because iOS 15 has no int8 constants, and round to
the same quantization grid as TFLite.

Usage:  uv run tools/models/convert.py [--work DIR]
        Writes DIR/{BasicPitch,YAMNet}.mlpackage, compiles them for iOS 15 and replaces the .mlmodelc
        folders in ios/Packages/RubatoModels/Sources/RubatoModels/Resources. Same input, same bytes.
Needs:  macOS with Xcode (coremlcompiler) and network access to files.pythonhosted.org.
Check:  uv run tools/models/compare.py
"""

import argparse
import hashlib
import json
import shutil
import subprocess
import tempfile
import urllib.request
import uuid
import zipfile
from pathlib import Path

import coremltools as ct
import numpy as np
from ai_edge_litert import schema_py_generated as schema
from coremltools.converters.mil import Builder as mb
from coremltools.converters.mil.mil import types
from coremltools.proto import Model_pb2

ROOT = Path(__file__).resolve().parents[2]
YAMNET_TFLITE = ROOT / "android/app/src/main/assets/models/yamnet.tflite"
RESOURCES = ROOT / "ios/Packages/RubatoModels/Sources/RubatoModels/Resources"
WHEEL_URL = (
    "https://files.pythonhosted.org/packages/99/0e/3a36d22562daeb0ae3c78ac78da3f8dba96543c5576ed57d4acb8ddbab5b/"
    "basic_pitch-0.4.0-py2.py3-none-any.whl"
)
WHEEL_SHA256 = "738adb503aae7fdfc7d1e1511aa0ce35052315f260a19531ef4c356708425db0"
NMP_IN_WHEEL = "basic_pitch/saved_models/icassp_2022/nmp.mlpackage/Data/com.apple.CoreML"
DEPLOYMENT_TARGET = "15.0"

FRAME_LENGTH = 400
FRAME_STEP = 160
FFT_LENGTH = 512


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def download_wheel(path: Path) -> None:
    if not path.exists():
        with urllib.request.urlopen(WHEEL_URL, timeout=60) as response:
            path.write_bytes(response.read())
    actual = sha256(path.read_bytes())
    if actual != WHEEL_SHA256:
        raise SystemExit(f"{path}: SHA-256 is {actual}, expected {WHEEL_SHA256}")


def write_package(path: Path, spec: Model_pb2.Model, weights: bytes) -> None:
    shutil.rmtree(path, ignore_errors=True)
    spec.description.metadata.userDefined.clear()
    data = path / "Data/com.apple.CoreML"
    (data / "weights").mkdir(parents=True)
    (data / "model.mlmodel").write_bytes(spec.SerializeToString(deterministic=True))
    (data / "weights/weight.bin").write_bytes(weights)
    ids = {name: str(uuid.uuid5(uuid.NAMESPACE_URL, f"rubato/{path.name}/{name}")).upper() for name in ("model", "weights")}
    manifest = {
        "fileFormatVersion": "1.0.0",
        "itemInfoEntries": {
            ids["model"]: {
                "author": "com.apple.CoreML",
                "description": "CoreML Model Specification",
                "name": "model.mlmodel",
                "path": "com.apple.CoreML/model.mlmodel",
            },
            ids["weights"]: {
                "author": "com.apple.CoreML",
                "description": "CoreML Model Weights",
                "name": "weights",
                "path": "com.apple.CoreML/weights",
            },
        },
        "rootModelIdentifier": ids["model"],
    }
    (path / "Manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")


def patch_zero_division(spec: Model_pb2.Model) -> None:
    blocks = list(spec.mlProgram.functions["main"].block_specializations.values())
    assert len(blocks) == 1
    operations = blocks[0].operations
    divisions = [i for i, op in enumerate(operations) if op.type == "real_div"]
    assert len(divisions) == 1
    index = divisions[0]
    division = operations[index]
    divisor = division.inputs["y"].arguments[0].name
    source = next(op for op in operations if any(out.name == divisor for out in op.outputs))
    template = next(op for op in operations if op.type == "const" and op.outputs[0].name.endswith("normalized_log_1_add_y"))

    floor = type(template)()
    floor.CopyFrom(template)
    floor.outputs[0].name = "divisor_floor"
    floor.attributes["name"].immediateValue.tensor.strings.values[0] = "divisor_floor"
    value = floor.attributes["val"].immediateValue.tensor.floats.values
    assert len(value) == 1
    value[0] = 1e-12

    safe = type(template)()
    safe.type = "maximum"
    safe.inputs["x"].arguments.add().name = divisor
    safe.inputs["y"].arguments.add().name = "divisor_floor"
    safe.outputs.add().CopyFrom(source.outputs[0])
    safe.outputs[0].name = "safe_divisor"
    safe.attributes["name"].CopyFrom(template.attributes["name"])
    safe.attributes["name"].immediateValue.tensor.strings.values[0] = "safe_divisor"

    division.inputs["y"].arguments[0].name = "safe_divisor"
    operations.insert(index, safe)
    operations.insert(index, floor)


def convert_basic_pitch(work: Path) -> Path:
    wheel = work / "basic_pitch-0.4.0.whl"
    download_wheel(wheel)
    with zipfile.ZipFile(wheel) as archive:
        spec = Model_pb2.Model.FromString(archive.read(f"{NMP_IN_WHEEL}/model.mlmodel"))
        weights = archive.read(f"{NMP_IN_WHEEL}/weights/weight.bin")
    patch_zero_division(spec)
    spec.description.metadata.author = "Spotify"
    spec.description.metadata.license = "Apache-2.0"
    spec.description.metadata.versionString = "basic-pitch 0.4.0"
    spec.description.metadata.shortDescription = (
        "Basic Pitch (ICASSP 2022), modified: the divisor of the log normalization is at least 1e-12."
    )
    package = work / "BasicPitch.mlpackage"
    write_package(package, spec, weights)
    return package


class TFLiteGraph:
    def __init__(self, path: Path):
        self.model = schema.ModelT.InitFromPackedBuf(path.read_bytes(), 0)
        self.graph = self.model.subgraphs[0]
        names = {value: name for name, value in vars(schema.BuiltinOperator).items() if not name.startswith("_")}
        self.operators = [(names[self._code(op)], op) for op in self.graph.operators]

    def _code(self, operator) -> int:
        code = self.model.operatorCodes[operator.opcodeIndex]
        return max(code.builtinCode, code.deprecatedBuiltinCode)

    def constant(self, index: int) -> np.ndarray:
        tensor = self.graph.tensors[index]
        dtype = {
            schema.TensorType.FLOAT32: np.float32,
            schema.TensorType.INT32: np.int32,
            schema.TensorType.INT8: np.int8,
        }[tensor.type]
        data = np.asarray(self.model.buffers[tensor.buffer].data, dtype=np.uint8).tobytes()
        return np.frombuffer(data, dtype=dtype).reshape([int(n) for n in tensor.shape])

    def shape(self, index: int) -> list[int]:
        return [int(n) for n in self.graph.tensors[index].shape]

    def scale(self, index: int) -> np.ndarray:
        return np.asarray(self.graph.tensors[index].quantization.scale, dtype=np.float64)

    def zero_point(self, index: int) -> int:
        zero_points = np.asarray(self.graph.tensors[index].quantization.zeroPoint)
        assert len(set(zero_points.tolist())) == 1
        return int(zero_points[0])


def same_padding(size: int, kernel: int, stride: int) -> tuple[int, int]:
    total = max((-(-size // stride) - 1) * stride + kernel - size, 0)
    return total // 2, total - total // 2


def windowed_dft(window: np.ndarray) -> np.ndarray:
    n = np.arange(FRAME_LENGTH)
    k = np.arange(FFT_LENGTH // 2 + 1)[:, None]
    phase = 2 * np.pi * ((k * n) % FFT_LENGTH) / FFT_LENGTH
    return np.concatenate([np.cos(phase) * window, -np.sin(phase) * window]).astype(np.float32)[:, None, :]


def quantized(x, scale: float, zero_point: int):
    """Integer grid minus its zero point, kept as float: round(x / scale) clipped to int8."""
    return mb.clip(
        x=mb.round(x=mb.mul(x=x, y=np.float32(1 / scale))),
        alpha=np.float32(-128 - zero_point),
        beta=np.float32(127 - zero_point),
    )


def build_yamnet(graph: TFLiteGraph):
    expected = (
        ["STRIDED_SLICE", "RESHAPE", "GATHER", "RESHAPE", "MUL", "PAD", "RESHAPE", "RFFT2D", "RESHAPE", "COMPLEX_ABS"]
        + ["FULLY_CONNECTED", "LOG", "RESHAPE", "QUANTIZE", "RESHAPE", "SPLIT", "CONV_2D"]
        + ["DEPTHWISE_CONV_2D", "CONV_2D"] * 13
        + ["MEAN", "FULLY_CONNECTED", "LOGISTIC", "DEQUANTIZE"]
    )
    assert [name for name, _ in graph.operators] == expected
    operators = [op for _, op in graph.operators]
    gather = graph.constant(operators[2].inputs[1])
    hop = FRAME_STEP // 80
    assert np.array_equal(gather, np.arange(96)[:, None] * hop + np.arange(5))
    window = graph.constant(operators[4].inputs[1])
    assert np.array_equal(graph.constant(operators[5].inputs[1]), [[0, 0], [0, FFT_LENGTH - FRAME_LENGTH]])
    mel, mel_offset = (graph.constant(i) for i in operators[10].inputs[1:])

    @mb.program(
        input_specs=[mb.TensorSpec(shape=(15600,), dtype=types.fp32)],
        opset_version=ct.target.iOS15,
    )
    def program(waveform):
        x = mb.reshape(x=waveform, shape=[1, 1, 15600])
        x = mb.conv(x=x, weight=windowed_dft(window), strides=[FRAME_STEP], pad_type="valid")
        x = mb.reshape(x=x, shape=[1, 2, FFT_LENGTH // 2 + 1, 96])
        x = mb.sqrt(x=mb.reduce_sum_square(x=x, axes=[1], keep_dims=False))
        x = mb.conv(x=x, weight=mel[:, :, None], bias=mel_offset, pad_type="valid")
        x = mb.log(x=x, epsilon=np.float32(0))
        x = mb.expand_dims(x=mb.transpose(x=x, perm=[0, 2, 1]), axes=[1])

        quantize = operators[13].outputs[0]
        x = quantized(x, graph.scale(quantize)[0], graph.zero_point(quantize))

        for name, op in graph.operators[16:43]:
            source, kernel, offset = op.inputs
            target = op.outputs[0]
            options = op.builtinOptions
            assert options.padding == schema.Padding.SAME
            assert options.fusedActivationFunction == schema.ActivationFunctionType.RELU6
            assert options.dilationHFactor == options.dilationWFactor == 1
            depthwise = name == "DEPTHWISE_CONV_2D"
            weight = graph.constant(kernel)
            weight = weight.transpose(3, 0, 1, 2) if depthwise else weight.transpose(0, 3, 1, 2)
            assert np.count_nonzero(graph.graph.tensors[kernel].quantization.zeroPoint) == 0
            multiplier = graph.scale(source)[0] * graph.scale(kernel) / graph.scale(target)[0]
            _, height, width, _ = graph.shape(source)
            top, bottom = same_padding(height, weight.shape[2], options.strideH)
            left, right = same_padding(width, weight.shape[3], options.strideW)
            x = mb.conv(
                x=x,
                weight=np.ascontiguousarray(weight, dtype=np.float32),
                bias=graph.constant(offset).astype(np.float32),
                strides=[options.strideH, options.strideW],
                pad_type="custom",
                pad=[top, bottom, left, right],
                groups=weight.shape[0] if depthwise else 1,
            )
            x = mb.mul(x=x, y=multiplier.astype(np.float32).reshape(1, -1, 1, 1))
            zero = graph.zero_point(target)
            low = max(-128, zero)
            high = min(127, zero + round(6 / graph.scale(target)[0]))
            x = mb.clip(x=mb.round(x=x), alpha=np.float32(low - zero), beta=np.float32(high - zero))

        source, target = operators[43].inputs[0], operators[43].outputs[0]
        x = mb.reduce_mean(x=x, axes=[2, 3], keep_dims=False)
        x = quantized(x, graph.scale(target)[0] / graph.scale(source)[0], graph.zero_point(target))

        source, kernel, offset = operators[44].inputs
        target = operators[44].outputs[0]
        multiplier = graph.scale(source)[0] * graph.scale(kernel) / graph.scale(target)[0]
        zero = graph.zero_point(target)
        x = mb.linear(
            x=x,
            weight=graph.constant(kernel).astype(np.float32),
            bias=graph.constant(offset).astype(np.float32),
        )
        x = mb.mul(x=x, y=np.float32(multiplier[0]))
        x = mb.clip(x=mb.round(x=x), alpha=np.float32(-128 - zero), beta=np.float32(127 - zero))

        target = operators[45].outputs[0]
        assert graph.scale(target)[0] == 1 / 256 and graph.zero_point(target) == -128
        x = mb.sigmoid(x=mb.mul(x=x, y=np.float32(graph.scale(operators[45].inputs[0])[0])))
        x = mb.clip(x=mb.round(x=mb.mul(x=x, y=np.float32(256))), alpha=np.float32(0), beta=np.float32(255))
        return mb.mul(x=x, y=np.float32(1 / 256), name="scores")

    return program


def convert_yamnet(work: Path) -> Path:
    program = build_yamnet(TFLiteGraph(YAMNET_TFLITE))
    pipeline = ct.PassPipeline.DEFAULT
    pipeline.remove_passes({"common::fuse_conv_scale"})
    model = ct.convert(
        program,
        convert_to="mlprogram",
        minimum_deployment_target=ct.target.iOS15,
        compute_precision=ct.precision.FLOAT32,
        pass_pipeline=pipeline,
        skip_model_load=True,
    )
    model.author = "Google"
    model.license = "Apache-2.0"
    model.version = "yamnet.tflite " + sha256(YAMNET_TFLITE.read_bytes())[:12]
    model.short_description = "YAMNet, rebuilt from the TFLite classification model with the same integer weights and rounding."
    with tempfile.TemporaryDirectory(dir=work) as temporary:
        saved = Path(temporary) / "YAMNet.mlpackage"
        model.save(str(saved))
        data = saved / "Data/com.apple.CoreML"
        spec = Model_pb2.Model.FromString((data / "model.mlmodel").read_bytes())
        weights = (data / "weights/weight.bin").read_bytes()
    package = work / "YAMNet.mlpackage"
    write_package(package, spec, weights)
    return package


def compile_into_resources(package: Path, work: Path) -> Path:
    compiled = work / f"{package.stem}.mlmodelc"
    shutil.rmtree(compiled, ignore_errors=True)
    subprocess.run(
        ["xcrun", "coremlcompiler", "compile", str(package), str(work)]
        + ["--platform", "ios", "--deployment-target", DEPLOYMENT_TARGET],
        check=True,
        timeout=300,
    )
    shipped = RESOURCES / compiled.name
    shutil.rmtree(shipped, ignore_errors=True)
    shutil.copytree(compiled, shipped)
    return shipped


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--work", type=Path, default=Path("/private/tmp/rubato-models/convert"))
    work = parser.parse_args().work.resolve()
    work.mkdir(parents=True, exist_ok=True)
    for package in (convert_basic_pitch(work), convert_yamnet(work)):
        shipped = compile_into_resources(package, work)
        for path in sorted(p for root in (package, shipped) for p in root.rglob("*") if p.is_file()):
            base = work if work in path.parents else RESOURCES
            print(f"{sha256(path.read_bytes())}  {path.stat().st_size:>8}  {path.relative_to(base)}")


if __name__ == "__main__":
    main()
