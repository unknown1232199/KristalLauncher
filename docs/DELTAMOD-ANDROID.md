# DELTARUNE mod compatibility on Android

KristalLauncher implements the Deltamod Modding Standard revision 7 as an Android-native adapter. It does not embed the Deltamod Electron desktop application and does not route GameMaker files through Kristal's .love patch pipeline.

## Current implementation

- ZIP modpacks with `meta.toml` and `modding.xml` at archive root.
- Metadata for DELTARUNE game IDs: `toby.deltarune`, `toby.deltarune.demo`, and `toby.deltarune.demolts`.
- Validated relative paths and per-chapter targeting.
- Global and chapter-specific activation, persisted across activities.
- `override` and `copy` are applied to a disposable chapter copy.
- Patched `data.win` is checked for FORM/GEN8/CODE before launch. Failed application deletes the working copy; selected game files are never modified.

## G3MTool compatibility status

G3MTool is not a drop-in Android executable. Its upstream CLI targets `.NET 9`, uses Roslyn C# scripting and UndertaleModLib, and bundles platform-specific xdelta executables. The upstream Linux ARM64 xdelta binary is built for Linux userspace and is not an Android/NDK binary.

The adapter recognizes `xdelta`, `g3mpatch`, and `csx` declarations but deliberately stops launch with a clear error when an enabled mod requires one of those engines. It never silently skips a patch or pretends it was applied.

## Next native-engine work

1. Build xdelta3 for Android arm64-v8a with the NDK and expose a private app-native interface.
2. Port the G3M patch reader/merger and required UndertaleModLib functionality to an Android-compatible runtime.
3. Evaluate CSX separately; it requires a compatible UTMT scripting environment and must not be treated as ordinary file copying.

Upstream references:
- Deltamod Modding Standard: https://github.com/deltamodders/modding-standard
- G3MTool: https://github.com/deltamodders/G3MTool-Deltamod
- Deltamod: https://github.com/deltamodders/deltamod
