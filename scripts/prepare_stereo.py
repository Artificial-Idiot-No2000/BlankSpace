"""Verify the optional pinned local stereo model and Android runtime.
With --fetch, download only missing inputs. No room or project data is uploaded.
"""
import argparse
from hashlib import sha256
from pathlib import Path
from urllib.request import urlopen
import tempfile

FOLDER = Path(__file__).resolve().parents[1] / "verification/stereo-feasibility"
ASSETS = (
    ("fast.onnx",
     "https://huggingface.co/nvidia/c-fast-foundationstereo/resolve/"
     "c71bfc0e017e140d41453d7da632cd5dd6208171/onnx/c_fast_foundationstereo_bp2_dynbatch_dynhw.onnx",
     "2c79bbb274dc0aef687a8732b987077e9e3aa26ff9dd653141cda48c57dad5d3"),
    ("onnxruntime-android-1.23.2.aar",
     "https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/"
     "1.23.2/onnxruntime-android-1.23.2.aar",
     "82048d1f462218adae4ba76477089ab0ba76093d84f733540066db1a8ba6b827"),
)

def check(name, url, expected, fetch):
    target = FOLDER / name
    if not target.exists():
        if not fetch:
            raise SystemExit(f"Missing {name}. Restore the offline assets or rerun with --fetch.")
        FOLDER.mkdir(exist_ok=True, parents=True)
        with tempfile.TemporaryDirectory(dir=FOLDER) as work:
            part = Path(work) / name
            with urlopen(url, timeout=130) as src, part.open("xb") as out:
                while data := src.read(262144):
                    out.write(data)
                    if out.tell() > 180_000_000:
                        raise SystemExit("Download exceeds the expected size.")
            verify(part, expected)
            if not target.exists():
                part.rename(target)
    verify(target, expected)
    print("OK", name, expected)

def verify(file, expected):
    digest = sha256()
    with file.open("rb") as stream:
        for block in iter(lambda: stream.read(262144), b""):
            digest.update(block)
    if digest.hexdigest() != expected:
        raise SystemExit(f"Unexpected SHA-256 for {file.name}. Original preserved.")

if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--fetch", action="store_true", help="Fetch missing files only")
    args = cli.parse_args()
    for spec in ASSETS:
        check(*spec, args.fetch)
