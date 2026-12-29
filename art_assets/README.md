# Art assets license

The artwork in `art_assets/` is licensed under the **GNU General Public License, version 3 only** (`GPL-3.0-only`). The complete license text is in [LICENSE.txt](LICENSE.txt).

This applies recursively to the artwork in this directory, including editable model sources (`.bbmodel`), models and material definitions (`.obj`, `.mtl`), textures and rendered images (`.png`), and artwork contained in asset archives (`.zip`).

You may redistribute and modify these art assets under the terms of GNU GPL version 3. They are distributed without any warranty, including the implied warranties of merchantability or fitness for a particular purpose; see the license for details.

Preserve existing author attributions and copyright notices. Any third-party materials with separate license notices remain governed by those notices; this statement does not replace their licenses.

The project's code, build scripts and documentation remain under the [MIT license](../LICENSE.txt), unless separately stated. This artwork license does not relicense the project's code. See also [THIRD_PARTY_NOTICES.txt](../THIRD_PARTY_NOTICES.txt).

## Source-to-export mapping

The item-by-item mapping between editable sources under `art_assets/` (as well as the build-time pixel-art compiler under `platforms/neoforge-1.21.1/media-art/`) and exported runtime assets under `resources/` and `packs/<id>/resources/` is maintained in:

- [`MANIFEST.json`](MANIFEST.json): machine-readable manifest covering every tracked file in `art_assets/`, validated automatically by `./gradlew verifyCompliance`.
- [`ASSET_MAP.md`](ASSET_MAP.md): human-readable mapping table and reverse-audit summary distinguishing GPL-3.0-only `art_assets/` exports from inherited KuaYue 0.3.9n (MIT) and third-party runtime assets.

Export scripts (such as `China_emu/CRH1/crh1a_bogey/export_bogeys.py`) and manifest/documentation files remain under the project [MIT license](../LICENSE.txt), as noted per entry in `MANIFEST.json`.

## Distributed copies

In release JARs (both NeoForge 1.21.1 and Forge 1.20.1), this document, the GPL text (`LICENSE.txt`), and the source-to-export mapping (`ASSET_MAP.md` and `MANIFEST.json`) are copied to `META-INF/licenses/hexie-art/`. The project MIT license and third-party notices are at `META-INF/LICENSE.txt` and `META-INF/THIRD_PARTY_NOTICES.txt`; the relative links above refer to the source tree.

The matching `-art-sources.zip` release artifact contains the `art_assets/` tree as it existed at build time (plus `media-art/` sources on NeoForge 1.21.1). Distributors should provide that archive alongside the mod and verify that it contains the editable sources for the GPL-covered artwork they distribute. This packaging notice does not assign a new license to unrelated runtime assets or replace third-party licenses.
