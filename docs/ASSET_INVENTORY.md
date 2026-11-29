# MSMConverter Asset Inventory & Copyright Compliance Report

This repository adheres to a strict **Copyright-Safe Asset Policy**. All proprietary *My Singing Monsters* and *My Singing Monsters Composer* assets (audio recordings, memory/picker sounds, loops, extracted portraits, UI graphics, logos, and proprietary fonts) have been permanently removed and replaced with original or permissively licensed assets.

---

## 1. Removed Proprietary / Copyrighted Assets

| Asset Category | Original Path / Pattern | Count | Action Taken |
| :--- | :--- | :---: | :--- |
| **Monster Singing Audio** | `app/src/main/assets/audio/sfx/Monsters/Singing/11-*_Monster_*.ogg` | 620 | **Deleted** and replaced with original synthesized instrument samples |
| **Loop Phrases** | `app/src/main/assets/audio/sfx/Monsters/Singing/*Loop*.ogg` | 149 | **Deleted** completely; loop playback now runs dynamically over original tracks/samples |
| **Memory / Picker Audio** | `app/src/main/assets/audio/sfx/Monsters/Picker/*-Memory.ogg` | 70 | **Deleted** directory and all files |
| **Game UI Bitmaps & Archives** | `app/src/main/assets/images/{background.jpg,panel.png,button_base.png,loadbar.png,loadbar_bg.png,assets.zip}` & `public/assets/aistudio/` | 8+ | **Deleted** completely; replaced with procedural Studio UI drawables |
| **Extracted Game Portraits** | `app/src/main/assets/images/portraits/*.png` (original raster sprites) | 67 | **Deleted** and replaced with uniform 128×128 original instrument portraits |
| **Proprietary / Extracted Fonts** | `app/src/main/assets/fonts/{Singing_Monstrous.ttf,Hobeaux-Bold.otf,font_Cooper_70.*,font_main_MSM.*,font_no_outline_black.*}` | 9 | **Deleted** completely |
| **Legacy Launcher Icon** | `app/src/main/res/mipmap-nodpi/ic_launcher.png` | 1 | **Deleted** and replaced with original adaptive launcher icon |

---

## 2. Newly Created Original Assets (First-Party)

| Asset Category | Location | Count | Specifications & Usage |
| :--- | :--- | :---: | :--- |
| **Synthesized Monster Instrument Library** | `app/src/main/assets/audio/sfx/Monsters/Singing/11-<CODE>_Monster_##.ogg` | 791 | Original synthesized 22050 Hz mono Ogg Vorbis samples covering all 67 composer slots across `strings`, `piano`, `brass`, `woodwind`, `guitar`, `bass`, `synth_*`, `chromatic_percussion`, `organ`, `reed`, `vocal`, and `percussion_*` families |
| **Original Studio SFX & Click Audio** | `app/src/main/assets/audio/sfx/Studio/{ui_tap,ui_confirm,ui_toggle,metronome_accent,metronome_tick,studio_ambient_loop}.ogg` | 6 | Original UI feedback taps/confirmations/toggles, metronome downbeat/beat clicks, and seamless 2.0s ambient loop (`studio_ambient_loop.ogg`) |
| **Original Instrument Portraits** | `app/src/main/assets/images/portraits/monster_portrait_square_<CODE>.png` | 67 | Original 128×128 RGBA PNG instrument family badges representing each slot's musical instrument without copyrighted character likenesses |
| **Procedural Visual Fallbacks** | `app/src/main/java/com/dragosdomini/msmtools/MonsterVisuals.kt` | 1 | Programmatic color palettes, instrument badges, and monograms rendered at runtime |
| **Adaptive Launcher Icon & Mipmaps** | `app/src/main/res/drawable/ic_launcher_*`, `mipmap-anydpi-v26/`, `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.png` | 14 | Original studio icon artwork on `#0B1014` adaptive background with circular mask variants |
| **Procedural Dark DAW Studio UI** | `app/src/main/java/com/dragosdomini/msmtools/MainActivity.kt` | 1 | Native Android gradient cards, rounded ripple studio buttons, progress bar, per-track mixer strips (`Mute`, `Solo`, `Volume`), and synchronized ensemble transport (`Play All Parts`, `Loop`, `Metronome Click`) |

---

## 3. Third-Party Open-Source Assets & Dependencies

### Bundled Fonts (`app/src/main/assets/fonts/`)
| Font File | License | Usage |
| :--- | :--- | :--- |
| `Caprasimo-Regular.ttf` | SIL Open Font License (OFL 1.1) | Studio headings & buttons |
| `Fredoka-VariableFont_wdth,wght.ttf` | SIL Open Font License (OFL 1.1) | Body & metadata typography |
| `MochiyPopOne-Regular.ttf` | SIL Open Font License (OFL 1.1) | Optional display face |
| `SourceCodePro-Black.ttf` | SIL Open Font License (OFL 1.1) | Technical/monospace accents |
| `OpenDyslexic-Bold.ttf` / `OpenDyslexic-Bold.otf` | Bitstream Vera / SIL OFL-compatible open license | Accessibility display font |

### Software Libraries (`app/build.gradle.kts`)
| Library / Tool | License | Purpose |
| :--- | :--- | :--- |
| `androidx.activity:activity-ktx:1.9.3` | Apache License 2.0 | Edge-to-edge & SAF file pickers |
| `net.jpountz.lz4:lz4:1.3.0` | Apache License 2.0 | `.msm` container compression/decompression |
| Chaquopy (`miditoolkit`, `mido`, `lz4`) | MIT / GPL-compatible Python tooling | Bidirectional MIDI ↔ `.msm` serialization engine |
| `junit:junit:4.13.2`, `org.json:json:20240303` | Eclipse Public License / JSON License | JVM unit tests |

---

## 4. Compatibility & Architecture Preservation

- **No proprietary MSM format breaking changes**: `mdata.json`, `MonsterMapping.kt`, `MsmConverter.kt`, `MidiQuantizer.kt`, `MsmPitchConverter.kt`, `mid2msm.py`, and `msm2mid.py` retain full binary `.msm` composition compatibility, 1/8–1/16–1/32 quantization, pitch/octave mapping, and cross-track CC64 sustain handling.
- **Technical Identifiers Only**: `.msm` numeric composer slot IDs and descriptive game compatibility metadata inside `mdata.json` remain strictly as format interoperability metadata; no copyrighted audio, graphic, or proprietary font files remain in the repository or compiled APK.
