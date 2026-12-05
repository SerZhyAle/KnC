"""Verify the KnC_26 transfer inventory and generated runtime copies."""
import argparse
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTENT = ROOT / "content"
LEGACY = CONTENT / "knc26"


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path)
    parser.add_argument("--generated", action="store_true")
    args = parser.parse_args()
    inventory = json.loads((LEGACY / "provenance.json").read_text(encoding="utf-8"))["files"]
    if not inventory:
        raise ValueError("Empty provenance inventory")
    for entry in inventory:
        for path in [CONTENT / entry["destination"]] + ([args.source / entry["source"]] if args.source else []):
            # An entry marked unpublished is absent from a checkout by design; where the file exists it is still judged.
            if entry.get("published", True) is False and not path.is_file():
                continue
            if not path.is_file() or digest(path) != entry["sha256"]:
                raise ValueError(f"Missing or mismatched file: {path}")
    assets = LEGACY / "public/assets"
    modes = json.loads((LEGACY / "visual-modes.json").read_text(encoding="utf-8"))["modes"]
    for mode in modes.values():
        for value in mode["sprites"].values():
            for name in value if isinstance(value, list) else [value]:
                if not (assets / name).is_file():
                    raise ValueError(f"Missing sprite: {name}")
    runtime = [(p, Path("assets") / p.relative_to(assets)) for p in assets.rglob("*") if p.is_file()]
    runtime += [(LEGACY / name, Path(name)) for name in ("visual-modes.json", "stomp-sound.json")]
    if args.generated:
        outputs = [
            CONTENT / "build/generated/assets/generateCanonicalContent/knc-content/knc26",
            CONTENT / "build/generated/kncContent/jvm/resources/knc-content/knc26",
            CONTENT / "build/generated/kncContent/js/resources/knc-content/knc26",
        ]
        for source, relative in runtime:
            for output in outputs:
                target = output / relative
                if not target.is_file() or digest(source) != digest(target):
                    raise ValueError(f"Missing or mismatched generated file: {target}")
    print(f"check-knc26-transfer: PASS ({len(inventory)} inventoried files, {len(runtime)} runtime files; generated={args.generated})")


if __name__ == "__main__":
    main()
