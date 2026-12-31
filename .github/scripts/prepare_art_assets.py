"""Check the NeoForge art source archive before publishing it alongside the JARs."""

import json
from pathlib import Path
import shutil
import subprocess
from zipfile import ZipFile


archives = list(Path("build/sources").glob("*-art-sources.zip"))
if len(archives) != 1:
    raise SystemExit(f"Expected one Gradle art source archive, found {archives}")

# Gradle verifies manifest coverage and required notices. Check the actual
# payload too, including every frame covered by a directory glob.
tracked = subprocess.check_output(["git", "ls-files", "-z", "--", "art_assets/"])
art = set(tracked.decode("utf-8").split("\0")) - {""}
manifest = json.loads(Path("art_assets/MANIFEST.json").read_text(encoding="utf-8"))
if not art or manifest["default_art_license"] != "GPL-3.0-only":
    raise SystemExit("Expected tracked artwork with a GPL-3.0-only default license")

expected = {name: Path(name) for name in art | {"LICENSE.txt", "THIRD_PARTY_NOTICES.txt"}}
for generator in manifest["build_generated_art"]:
    source = Path(generator["source"])
    expected[f"media-art/{source.name}"] = source
    for texture in generator["input_textures"]:
        relative = Path(texture).relative_to("resources/common/assets/hexie/textures")
        expected[f"media-art/textures/{relative}"] = Path(texture)

with ZipFile(archives[0]) as archive:
    files = [entry.filename for entry in archive.infolist() if not entry.is_dir()]
    if len(files) != len(set(files)):
        raise SystemExit("Duplicate files in the art source archive")
    missing = expected.keys() - set(files)
    if missing:
        raise SystemExit(f"Missing files in the art source archive: {sorted(missing)[:10]}")
    extra = {name for name in files if name.startswith("art_assets/")} - art
    if extra:
        raise SystemExit(f"Untracked artwork in the archive: {sorted(extra)[:10]}")
    for name, source in expected.items():
        if archive.read(name) != source.read_bytes():
            raise SystemExit(f"Archived file differs from the checkout: {name}")

shutil.copyfile(archives[0], "build/art_assets.zip")
print(f"Verified {len(art)} tracked art_assets files and staged build/art_assets.zip")
