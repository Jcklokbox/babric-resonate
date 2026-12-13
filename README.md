# Babric Resonate

[Русский README](README.ru.md)

Binaural audio for **Minecraft Java Beta 1.7.3** on Babric. This is a client-side mod for stereo headphones. Turn your character's head to locate a sound. If the source is behind a wall, open a passage to your left or right: the sound should come from the opening.

**Version 0.2.1 (alpha).** Positional effects now use Beta’s distance curve. A common correction for the bundled headphone profile restores lost bass without flattening left/right differences. World mode reduces persistent cancellation between a source and its reflections. Walls, openings and water still change the sound. See the [measurements and limitations](CHECKS.md) (Russian).

### Installation

1. Use **Java 17** and a **Beta b1.7.3 Babric** instance. Make sure the game's sound works before installing. This is not the 1.7.3 release or modern Fabric.
2. [Download the 0.2.1 JAR](https://raw.githubusercontent.com/Jcklokbox/babric-resonate/main/dist/resonate-0.2.1.jar). Close the game and put only `resonate-0.2.1.jar` in the instance's `mods` folder. In Prism Launcher, use **Edit → Mods → Add file**. Remove the old JAR if upgrading. Existing 0.1.3 and 0.2.0 configs still work. If you turned your headphones up to compensate for the old build, turn them back down before testing.
3. Disable other acoustics mods and system-level virtual 7.1 audio. Enter a world and press **Ctrl+L**. The log line `[Resonate] HRTF SADIE II D1` confirms the profile loaded. If you see `Vanilla fallback`, the mod leaves normal game audio in place and logs why.

For a rollback, install just [0.2.0](dist/resonate-0.2.0.jar) or [0.1.3](dist/resonate-0.1.3.jar), never two builds together. To uninstall, close the game and remove the JAR. No world changes are needed. See the [guide](GUIDE.md) (Russian) for settings and material parameters.

| In-game shortcut | What it does |
| --- | --- |
| **Ctrl+K** | Cycles through world acoustics, vanilla sound, and HRTF only. Trigger a new sound after switching to compare modes. |
| **Ctrl+J** | Cycles through low, balanced, and high quality. The default is balanced. |
| **Ctrl+L** | Logs mixer status, active sources, buffers, and underruns. |

### Level controls

The game’s Sound slider still controls effects, and `gain` in `config/resonate.properties` is a separate 0–1 trim. Missing keys take the defaults below. No config reset is needed.

| Key | Default | Effect |
| --- | --- | --- |
| `distanceModel` | `beta` | Linear range: 16 blocks for normal effects, extended for loud events and records. Set `inverse` to restore the previous 1/r falloff. |
| `profileEQ` | `true` | Correct the shared spectral tilt of the bundled profile only. Custom MHR files are unaffected. |
| `reflectionGuard` | `true` | Reduce mirrored arrivals when their sustained phase opposition makes the combined signal quieter than its direct path. Does not lift the direct sound, diffraction or reverb. |

### What it simulates

- **Binaural hearing.** Measured SADIE II D1 impulse responses model elevation and differences in arrival time between the ears relative to the character's head. No physical head tracker is required.
- **Obstacles.** The mod uses loaded blocks, their shapes and thickness, and material coefficients across three frequency bands. For high-priority sounds it searches for paths through openings and around edges.
- **Reflections.** Early reflections have a direction and delay. The late reverberation is estimated from the space's decay. See the [acoustic model and references](ACOUSTICS.md) (Russian). The geometry is updated as the player moves or blocks change.

This is an approximation, not a full wave simulation. The first arrival delay is set when the sound starts. Directions and levels update while you move. The delay of a continuing reflection stays fixed until a sufficiently quiet pause to prevent false changes in pitch. Lower-priority sources use simpler processing under heavy load. The same HRTF profile is used for everyone, so perceived elevation varies between listeners. Menu music and UI clicks do not pass through world acoustics.

### Compatibility and testing

The client audio path was tested on Linux x86-64 with Java 17 and Babric `0.15.6-babric.2`, both without StationAPI and with `StationAPI 2.0.0-alpha.6.5`. The mod does not need any additional native libraries. Other OS and version combinations are untested. The tests run the client loader and the real sound manager with a virtual audio output. The level probe compares 14 isolated events per mode, including front, back, left, right, above, below, a quieter game slider and two stone-step positions. Across 12 matching cases free from driver underruns, mean absolute level error relative to vanilla fell from 11.81 to 0.71 dB for HRTF and from 11.96 to 0.78 dB for World in open air. A separate 25-second stress test on a busy virtual machine accepted all 156 events but recorded 22 buffer underruns. Reproduce the comparison with `python3 tools/driver_ab.py dist/resonate-0.2.0.jar` after building with tests. These measurements do not establish loudness on your particular headphones or measure in-game FPS.

### Build

From the repository root, use JDK 17, Python 3.9 or later, and curl. The first build needs internet access to download and verify the dependencies. The Minecraft client and audio assets are not included. Use your own licensed copy of the game.

```bash
python3 build.py
```

Output: `build/dist/resonate-0.2.1.jar`. SHA-256 of the verified build:

```text
a7b68a3d9739de4bb6894d9cc2260e02561417578a882bdbd209c13e7e8f0bf7
```

```bash
# Check HRTF without the game or an audio device
java -jar build/dist/resonate-0.2.1.jar --check

# Test geometry, movement, and the Babric and StationAPI audio paths on Linux x86-64
python3 build.py --station
```

Do not install the test `probe.jar` in your game instance. See the [guide](GUIDE.md) (Russian) for `--offline`, `--client`, `--test`, and the standalone listening test.

### Licenses

- Original Babric Resonate code: [MIT](LICENSE).
- HRTF profile: C. Armstrong, L. Thresh, G. Kearney, The Audio Lab, University of York, [SADIE II Database](https://www.york.ac.uk/sadie-project/database.html), D1 (KU100), © University of York, 2018. [Database release on Zenodo](https://zenodo.org/records/10886409). The data is licensed under [Apache 2.0](src/main/resources/LICENSE-SADIE.txt). See the [notice](src/main/resources/NOTICE.txt).
- `Resonate.mhr` is a byte-for-byte copy of [Default HRTF.mhr from OpenAL Soft 1.23.1](https://github.com/kcat/openal-soft/blob/1.23.1/hrtf/Default%20HRTF.mhr) under a different filename. See the [profile and format documentation](https://github.com/kcat/openal-soft/blob/master/docs/hrtf.txt). OpenAL Soft itself is not bundled.
- [Babric](https://maven.glass-launcher.net/babric/babric/), [StationAPI](https://github.com/ModificationStation/StationAPI), and the game are distributed separately. [Minecraft EULA](https://www.minecraft.net/en-us/eula).

*Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.*
