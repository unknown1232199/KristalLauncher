# Runtime attribution

KristalLauncher is being prepared to work with the separate **gmRunner** GameMaker runtime.

- Runtime project: https://github.com/KliffDesaix/gmrunner
- Runtime license: GNU General Public License v3.0 or later.
- SDL2: https://github.com/libsdl-org/SDL (zlib license).
- The runtime is built as a separate Android application. It is not yet linked into KristalLauncher or capable of receiving a chapter directly from the library.
- gmRunner supports GameMaker bytecode builds; YYC builds are not supported.
- Users must provide their own legally obtained game files. KristalLauncher and gmRunner do not include DELTARUNE game data.

The gmrunner-runtime.yml workflow builds an ARM64 APK from the upstream gmRunner and SDL2 repositories. The upstream source and its notices remain available at the links above.
