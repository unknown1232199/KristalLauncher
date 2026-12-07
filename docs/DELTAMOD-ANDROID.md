# DELTARUNE mod compatibility on Android

KristalLauncher implements the Deltamod Modding Standard revision 7 as an Android-native adapter. It does not embed the Deltamod Electron desktop application and does not route GameMaker files through Kristal's .love patch pipeline.

## Supported imports

- Deltamod ZIP packages with `meta.toml` and `modding.xml`.
- Traditional mod ZIPs containing replacement files, including a complete `data.win`.
- Traditional mod folders imported through the folder picker.
- Chapter-specific installation and global installation.
- ZIPs wrapped in a single directory named after the archive are flattened during import.
- `override` and `copy` replace files in a disposable chapter copy.
- Loose `.xdelta` / `.vcdiff` files are treated as patches for `data.win` unless the filename already identifies a target file.

## Xdelta on Android

The app builds an Android arm64-v8a JNI decoder with the NDK. It applies an Xdelta patch against the selected working-copy target and writes to a temporary output first. The base file is preserved if decoding or replacement fails. The bundled decoder source is Xdelta3 3.0.11 from the Android port by hsicen, under Apache-2.0; see `app/src/main/cpp/xdelta3/LICENSE`.

## G3MTool compatibility status

G3MTool's `.g3mpatch` resource merger and CSX execution are not yet ported. G3MTool is not a drop-in Android executable: its upstream CLI depends on .NET, UndertaleModLib, Roslyn scripting, and platform-specific tools. Enabled `.g3mpatch` and `.csx` mods therefore stop launch with a clear error rather than being silently ignored.

## Safety and ordering

Mods are applied in deterministic alphabetical order, with Global first and the selected chapter second. Later overrides win. Xdelta patches are applied sequentially to the current working copy, so each patch sees earlier successful changes. The original selected game folder is never patched. Each launch starts from a fresh copy, and a failed patch removes the incomplete working copy.

Upstream references:
- Deltamod Modding Standard: https://github.com/deltamodders/modding-standard
- G3MTool: https://github.com/deltamodders/G3MTool-Deltamod
- Deltamod: https://github.com/deltamodders/deltamod
- Xdelta3 Android port: https://github.com/hsicen/Xdelta3ForAndroid
