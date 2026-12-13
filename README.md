# Babric Resonate

[Русский README](README.ru.md)

Binaural audio for **Minecraft Java Beta 1.7.3** on Babric. This is a client-side mod for stereo headphones. Turn your character's head to locate a sound. If the source is behind a wall, open a passage to your left or right: the sound should come from the opening.

**Version 0.2.0 (alpha).** World-mode reflections no longer bend the pitch of sounds already playing as you move or jump. This release adds two-surface reflections, frequency-dependent reflection from finite faces, and improvements to diffraction, water transmission and late reverberation. See [measurements and limitations](CHECKS.md) (Russian).

### Installation

1. Use **Java 17** and a **Beta b1.7.3 Babric** instance. Make sure the game's sound works before installing. This is not the 1.7.3 release or modern Fabric.
2. [Download the 0.2.0 JAR](https://raw.githubusercontent.com/Jcklokbox/babric-resonate/main/dist/resonate-0.2.0.jar). Close the game and put only `resonate-0.2.0.jar` in the instance's `mods` folder. In Prism Launcher, use **Edit → Mods → Add file**. Remove the old JAR if upgrading. The 0.1.3 config still works.
3. Disable other acoustics mods and system-level virtual 7.1 audio. Enter a world and press **Ctrl+L**. The log line `[Resonate] HRTF SADIE II D1` confirms the profile loaded. If you see `Vanilla fallback`, the mod leaves normal game audio in place and logs why.

To uninstall, close the game and remove the JAR. No world changes are needed. See the [guide](GUIDE.md) (Russian) for settings and material parameters.

| In-game shortcut | What it does |
| --- | --- |
| **Ctrl+K** | Cycles through world acoustics, vanilla sound, and HRTF only. Trigger a new sound after switching to compare modes. |
| **Ctrl+J** | Cycles through low, balanced, and high quality. The default is balanced. |
| **Ctrl+L** | Logs mixer status, active sources, buffers, and underruns. |

### What it simulates

- **Binaural hearing.** Measured SADIE II D1 impulse responses model elevation and differences in arrival time between the ears relative to the character's head. No physical head tracker is required.
- **Obstacles.** The mod uses loaded blocks, their shapes and thickness, and material coefficients across three frequency bands. For high-priority sounds it searches for paths through openings and around edges.
- **Reflections.** Early reflections have a direction and delay. The late reverberation is estimated from the space's decay. See the [acoustic model and references](ACOUSTICS.md) (Russian). The geometry is updated as the player moves or blocks change.

This is an approximation, not a full wave simulation. The first arrival delay is set when the sound starts. Its direction and the timing between reflections can still change. Lower-priority sources use simpler processing under heavy load. The same HRTF profile is used for everyone, so perceived elevation varies between listeners. Menu music and UI clicks do not pass through world acoustics.

### Compatibility and testing

The client audio path was tested on Linux x86-64 with Java 17 and Babric `0.15.6-babric.2`, both without StationAPI and with `StationAPI 2.0.0-alpha.6.5`. The mod does not need any additional native libraries. Other OS and version combinations are untested. The tests run the client loader and the real sound manager with a virtual audio output. In a controlled, single-voice jump test using the real game sound manager and OpenAL, unwanted sideband energy was 26.56 dB lower than in 0.1.3. A separate 25-second stress run accepted 156 events and recorded four OpenAL underruns. These tests do not measure in-game FPS or latency on a particular pair of headphones.

### Build

From the repository root, use JDK 17, Python 3.9 or later, and curl. The first build needs internet access to download and verify the dependencies. The Minecraft client and audio assets are not included. Use your own licensed copy of the game.

```bash
python3 build.py
```

Output: `build/dist/resonate-0.2.0.jar`. SHA-256 of the verified build:

```text
c57b1c9c8a430c16015070296f7db1b1f61be434926ce4b81a558ac762b85fe7
```

```bash
# Check HRTF without the game or an audio device
java -jar build/dist/resonate-0.2.0.jar --check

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
