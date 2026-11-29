
"""
Unified My Singing Monsters converter.

Android uses this module for both conversion directions.

MIDI -> MSM:
    convert_midi_data_to_msm()
    Receives parsed MIDI data from the Android MIDI reader.
    Handles monster assignments, pitch ranges, octave correction,
    XML generation, and LZ4 compression in Python.

MSM -> MIDI:
    convert_msm_to_midi()
    Uses the existing MSM-to-MIDI backend.

The older file-based MIDI converter remains available for compatibility.
Do not delete mid2msm.py or msm2mid.py yet.
"""

import importlib
import json
import math
import os
import threading
import xml.etree.ElementTree as ET

import lz4.block


# --------------------------------------------------
# FILE SETTINGS
# --------------------------------------------------

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
MONSTER_DATA_PATH = os.path.join(BASE_DIR, "mdata.json")

_CONVERSION_LOCK = threading.RLock()

_midi_to_msm_engine = None
_msm_to_midi_engine = None


# --------------------------------------------------
# MSM NOTE MAPPING
# --------------------------------------------------

# These are the notes the MSM Composer format stores.
# Sounding MIDI pitches are converted to these values
# using each monster's pitch_segments data.

MIDI_TO_MSM_NOTE = {
    58: 31,
    59: 28,
    60: 32,
    61: 33,
    62: 36,
    63: 37,
    64: 40,
    65: 44,
    66: 45,
    67: 48,
    68: 49,
    69: 52,
    70: 53,
    71: 56,
    72: 60,
    73: 61,
    74: 64,
    75: 65,
    76: 68,
    77: 72,
    78: 73,
    79: 76,
    80: 77,
    81: 80,
    82: 81,
    83: 84,
    84: 85,
}

VALID_WRITTEN_PITCHES = set(MIDI_TO_MSM_NOTE.keys())
VALID_MSM_NOTE_CODES = set(MIDI_TO_MSM_NOTE.values())

# Canonical General MIDI percussion (35..87) -> Composer written note slot (58..84).
# Matches Kotlin MonsterMapping.percussionGmToWritten byte-for-byte.
PERCUSSION_GM_TO_WRITTEN = {
    35: 58, 36: 59, 37: 60, 38: 61, 39: 62, 40: 63,
    41: 64, 43: 64,
    42: 65, 44: 66, 46: 67,
    45: 68, 47: 68,
    48: 69, 50: 69,
    49: 70, 52: 71, 55: 71, 57: 71,
    51: 72, 59: 72, 53: 73,
    54: 74, 56: 75,
    60: 76, 61: 76,
    62: 77, 63: 77, 64: 78,
    65: 79, 66: 79,
    67: 80, 68: 80,
    69: 81, 70: 81, 82: 81,
    75: 82, 76: 82, 77: 82, 85: 82,
    73: 83, 74: 83, 78: 83, 79: 83, 86: 83, 87: 83,
    58: 84, 71: 84, 72: 84, 80: 84, 81: 84, 83: 84, 84: 84,
}

# Try the smallest whole-track octave shift first.
# Negative shifts win ties, matching the existing project logic.
OCTAVE_SHIFTS = sorted(
    range(-144, 145, 12),
    key=lambda shift: (abs(shift), shift)
)


# --------------------------------------------------
# LOAD CONVERSION ENGINES
# --------------------------------------------------

def _load_midi_to_msm_engine():
    global _midi_to_msm_engine

    if _midi_to_msm_engine is None:
        try:
            _midi_to_msm_engine = importlib.import_module("mid2msm")
        except Exception as exc:
            raise RuntimeError(
                "Could not load the legacy MIDI-to-MSM converter: {}".format(
                    exc
                )
            )

    return _midi_to_msm_engine


def _load_msm_to_midi_engine():
    global _msm_to_midi_engine

    if _msm_to_midi_engine is None:
        try:
            _msm_to_midi_engine = importlib.import_module("msm2mid")
        except Exception as exc:
            raise RuntimeError(
                "Could not load the MSM-to-MIDI converter: {}".format(exc)
            )

    return _msm_to_midi_engine


# --------------------------------------------------
# MONSTER DATABASE
# --------------------------------------------------

def load_monster_data():
    """
    Load and validate the monster database.
    """

    if not os.path.isfile(MONSTER_DATA_PATH):
        raise FileNotFoundError(
            "Monster database not found: {}".format(MONSTER_DATA_PATH)
        )

    try:
        with open(MONSTER_DATA_PATH, "r", encoding="utf-8") as file:
            data = json.load(file)

    except Exception as exc:
        raise ValueError(
            "Could not read the monster database: {}".format(exc)
        )

    if not isinstance(data, dict):
        raise ValueError("The monster database has an invalid format.")

    return data


def _is_percussion_monster(monster):
    """
    Return True if the monster is an unpitched percussion monster.
    """

    role = str(monster.get("role", "")).strip().lower()
    if role == "percussion":
        return True
    if role in ("melodic", "pitched_percussion"):
        return False

    return (
        not monster.get("pitch_segments")
        and int(monster.get("midi_bank_select_msb", 0)) in range(122, 128)
    )


def _has_verified_pitch_data(monster):
    if _is_percussion_monster(monster):
        return False

    segments = monster.get("pitch_segments")
    if not isinstance(segments, list) or not segments:
        return False

    if "pitch_verified" in monster and not bool(monster["pitch_verified"]):
        return False

    return True


def _get_monster_segments(monster):
    """
    Return validated sounding-pitch segments for a monster.

    Segment format:
        [lowest sounding pitch, highest sounding pitch, offset]

    Written MSM pitch:
        sounding pitch - offset

    Written pitches must be supported by MIDI_TO_MSM_NOTE.
    """

    monster_name = monster.get("name", "unknown monster")

    if _is_percussion_monster(monster):
        raise ValueError(
            "Percussion monster '{}' uses rhythmic event mapping rather than melodic pitch segments.".format(
                monster_name
            )
        )

    if not _has_verified_pitch_data(monster):
        raise ValueError(
            "Monster '{}' does not have verified MSM Composer pitch range data.".format(
                monster_name
            )
        )

    segments = monster["pitch_segments"]

    validated = []

    for segment in segments:

        if not isinstance(segment, (list, tuple)) or len(segment) != 3:
            raise ValueError(
                "Invalid pitch segment for {}.".format(monster_name)
            )

        low, high, offset = (
            int(segment[0]),
            int(segment[1]),
            int(segment[2])
        )

        if low < 0 or high > 127 or high < low:
            raise ValueError(
                "Invalid pitch segment bounds for {}.".format(monster_name)
            )

        written_low = low - offset
        written_high = high - offset

        if (
            written_low not in MIDI_TO_MSM_NOTE
            or written_high not in MIDI_TO_MSM_NOTE
        ):
            raise ValueError(
                "Pitch segment for {} does not map to valid MSM notes."
                .format(monster_name)
            )

        validated.append([low, high, offset])

    return validated


# --------------------------------------------------
# MONSTER RESOLUTION
# --------------------------------------------------

def _extract_bank_msb_and_lsb(track_or_bank):
    """
    Extract (bank_msb, bank_lsb) cleanly without confusing LSB with MSB.

    Android stores 14-bit bank as (MSB << 7) | LSB, and modern payloads also
    provide explicit "bank_msb" and "bank_lsb" fields.
    """

    if isinstance(track_or_bank, dict):
        if "bank_msb" in track_or_bank:
            msb = int(track_or_bank.get("bank_msb", 0)) & 0x7F
            lsb = int(track_or_bank.get("bank_lsb", int(track_or_bank.get("bank", 0)) & 0x7F)) & 0x7F
            return msb, lsb
        raw_bank = int(track_or_bank.get("bank", 0))
    else:
        raw_bank = int(track_or_bank)

    return (raw_bank >> 7) & 0x7F, raw_bank & 0x7F


def _is_percussion_track(track):
    if bool(track.get("is_percussion", False)):
        return True
    if int(track.get("channel", 0)) == 9:
        return True
    bank_msb, _ = _extract_bank_msb_and_lsb(track)
    return bank_msb == 120 or (122 <= bank_msb <= 128)


def _resolve_monster(track, monster_data):
    """
    Resolve the approved monster assignment first.

    If no assignment was supplied, use exact MIDI
    program and bank matching constrained by track role.
    """

    assigned_id = track.get("monster_id")

    if assigned_id is not None:
        monster_id = str(int(assigned_id))

        monster = monster_data.get(monster_id)

        if monster is None:
            raise ValueError(
                "Selected monster ID {} does not exist.".format(
                    monster_id
                )
            )

        return monster_id, monster

    program = int(track.get("program", -1))
    bank_msb, _ = _extract_bank_msb_and_lsb(track)
    percussion_track = _is_percussion_track(track)

    for monster_id, monster in monster_data.items():
        if percussion_track != _is_percussion_monster(monster):
            continue

        if (
            int(monster.get("midi_program", -1)) == program
            and int(monster.get("midi_bank_select_msb", 0)) == bank_msb
        ):
            return monster_id, monster

    raise ValueError(
        "No exact monster mapping was found for {}.\n\n"
        "MIDI program: {}\n"
        "MIDI bank MSB: {}\n\n"
        "Select a monster manually before exporting.".format(
            track.get("name", "unnamed track"),
            program,
            bank_msb
        )
    )


# --------------------------------------------------
# PITCH CONVERSION
# --------------------------------------------------

def _written_pitch(sounding_pitch, segments):
    """
    Convert one sounding MIDI pitch into its stored MSM pitch.

    The first matching segment wins.
    """

    for low, high, offset in segments:

        if low <= sounding_pitch <= high:

            written = sounding_pitch - offset

            if written in MIDI_TO_MSM_NOTE:
                return written

    return None


def _find_whole_track_shift(pitches, segments):
    """
    Find one octave shift that makes every note playable.

    Using one shift preserves the original melodic intervals.
    """

    for shift in OCTAVE_SHIFTS:

        converted = []

        for pitch in pitches:

            written = _written_pitch(
                pitch + shift,
                segments
            )

            if written is None:
                converted = []
                break

            converted.append(written)

        if len(converted) == len(pitches):
            return shift, converted

    return None, None


def _find_single_note_shift(pitch, segments):
    """
    Find the smallest octave shift for one note.

    This is the fallback when no single octave shift can
    accommodate the entire track.

    It preserves each note's pitch class, but different
    notes may receive different octave shifts.
    """

    for shift in OCTAVE_SHIFTS:

        written = _written_pitch(
            pitch + shift,
            segments
        )

        if written is not None:
            return shift, written

    return None, None


def _convert_track_pitches(
    track,
    monster,
    allow_per_note_folding=False
):
    """
    Convert every note in a track using its assigned monster.

    Strategy:
      - Unpitched percussion monsters map rhythmic note events cleanly into
        valid MSM note slots without melodic octave folding.
      - Melodic / pitched-percussion monsters require verified pitch_segments
        and one consistent whole-track octave shift by default.
      - Silent per-note octave folding is disabled unless explicitly enabled.
    """

    notes = track.get("notes", [])

    if not notes:
        raise ValueError(
            "Track {} contains no notes.".format(
                track.get("name", "unnamed track")
            )
        )

    original_pitches = [
        int(note["pitch"])
        for note in notes
    ]

    if any(pitch < 0 or pitch > 127 for pitch in original_pitches):
        raise ValueError(
            "Track {} contains an invalid MIDI pitch.".format(
                track.get("name", "unnamed track")
            )
        )

    if _is_percussion_monster(monster):
        unmapped = sorted({p for p in original_pitches if p not in PERCUSSION_GM_TO_WRITTEN})
        if unmapped:
            raise ValueError(
                "Track '{}' contains drum note(s) {} outside standard GM percussion (35..87) "
                "that cannot be represented faithfully in Composer for '{}'.".format(
                    track.get("name", "unnamed track"),
                    unmapped,
                    monster.get("name", "unknown monster")
                )
            )

        written_pitches = [PERCUSSION_GM_TO_WRITTEN[pitch] for pitch in original_pitches]
        converted_notes = [MIDI_TO_MSM_NOTE[pitch] for pitch in written_pitches]

        slot_sources = {}
        for orig, written in zip(original_pitches, written_pitches):
            slot_sources.setdefault(written, set()).add(orig)
        merged_slots = sum(1 for srcs in slot_sources.values() if len(srcs) > 1)

        return {
            "notes": converted_notes,
            "written_pitches": written_pitches,
            "whole_track_shift": 0,
            "applied_shifts": [0 for _ in original_pitches],
            "per_note_fallback": False,
            "percussion_mode": True,
            "merged_percussion_slots": merged_slots,
            "original_minimum": min(original_pitches),
            "original_maximum": max(original_pitches),
            "adjusted_minimum": min(written_pitches),
            "adjusted_maximum": max(written_pitches),
        }

    segments = _get_monster_segments(monster)

    whole_shift, written_pitches = _find_whole_track_shift(
        original_pitches,
        segments
    )

    per_note_fallback = False
    applied_shifts = []

    if whole_shift is not None:

        applied_shifts = [
            whole_shift
            for _ in original_pitches
        ]

    elif not allow_per_note_folding:

        raise ValueError(
            "Track '{}' (MIDI pitches {}..{}) cannot fit inside the playable "
            "range of '{}' under a single consistent octave shift. "
            "Choose another compatible monster or adjust the part.".format(
                track.get("name", "unnamed track"),
                min(original_pitches),
                max(original_pitches),
                monster.get("name", "unknown monster")
            )
        )

    else:

        per_note_fallback = True
        written_pitches = []

        for pitch in original_pitches:

            shift, written = _find_single_note_shift(
                pitch,
                segments
            )

            if written is None:
                raise ValueError(
                    "Pitch {} in track {} cannot fit the range of {}. "
                    "Choose another monster or transpose the part.".format(
                        pitch,
                        track.get("name", "unnamed track"),
                        monster.get("name", "unknown monster")
                    )
                )

            applied_shifts.append(shift)
            written_pitches.append(written)

    # Hard serialization invariant: every melodic written pitch MUST stay in 58..84.
    if any(pitch not in VALID_WRITTEN_PITCHES for pitch in written_pitches):
        raise ValueError(
            "Internal invariant violation: melodic written pitch fell outside 58..84."
        )

    converted_notes = [
        MIDI_TO_MSM_NOTE[pitch]
        for pitch in written_pitches
    ]

    return {
        "notes": converted_notes,
        "written_pitches": written_pitches,
        "whole_track_shift": whole_shift,
        "applied_shifts": applied_shifts,
        "per_note_fallback": per_note_fallback,
        "percussion_mode": False,
        "merged_percussion_slots": 0,
        "original_minimum": min(original_pitches),
        "original_maximum": max(original_pitches),
        "adjusted_minimum": min(
            pitch + shift
            for pitch, shift in zip(original_pitches, applied_shifts)
        ),
        "adjusted_maximum": max(
            pitch + shift
            for pitch, shift in zip(original_pitches, applied_shifts)
        ),
    }


# --------------------------------------------------
# MIDI DATA VALIDATION
# --------------------------------------------------

def _validate_midi_payload(payload, minimum_note):
    if not isinstance(payload, dict):
        raise ValueError("The MIDI conversion data is invalid.")

    if minimum_note not in (8, 16, 32):
        raise ValueError(
            "Minimum note must be 8, 16, or 32."
        )

    ticks_per_beat = int(payload.get("ticks_per_beat", 0))
    tempo = int(payload.get("tempo", 0))
    numerator = int(payload.get("time_numerator", 0))
    denominator = int(payload.get("time_denominator", 0))

    if ticks_per_beat <= 0:
        raise ValueError("Invalid MIDI ticks-per-beat value.")

    if tempo not in range(1, 1001):
        raise ValueError("Invalid MIDI tempo: {}.".format(tempo))

    if numerator not in range(1, 13):
        raise ValueError("Invalid MIDI time signature numerator.")

    if denominator not in (2, 4, 8):
        raise ValueError("Invalid MIDI time signature denominator.")

    tracks = payload.get("tracks")

    if not isinstance(tracks, list) or not tracks:
        raise ValueError("The MIDI contains no instrument tracks.")

    for track_index, track in enumerate(tracks):

        if not isinstance(track, dict):
            raise ValueError(
                "Invalid MIDI track data at index {}.".format(track_index)
            )

        notes = track.get("notes", [])

        if not isinstance(notes, list):
            raise ValueError(
                "Invalid note list in track {}.".format(track_index)
            )

        for note in notes:

            pitch = int(note.get("pitch", -1))
            start = int(note.get("start_tick", -1))
            end = int(note.get("end_tick", -1))

            if pitch not in range(128):
                raise ValueError(
                    "Invalid MIDI pitch in track {}.".format(
                        track.get("name", track_index)
                    )
                )

            if start < 0 or end <= start:
                raise ValueError(
                    "Invalid note timing in track {}.".format(
                        track.get("name", track_index)
                    )
                )

    raw_tempo_changes = payload.get("tempo_changes")
    tempo_changes = []
    if raw_tempo_changes is not None:
        if not isinstance(raw_tempo_changes, list):
            raise ValueError("Invalid MIDI tempo_changes format.")
        for idx, ev in enumerate(raw_tempo_changes):
            if not isinstance(ev, dict):
                raise ValueError("Invalid MIDI tempo event at index {}.".format(idx))
            ev_tick = int(ev.get("tick", -1))
            ev_micros = int(ev.get("micros", 0))
            ev_bpm = int(ev.get("bpm", 0))
            if ev_tick < 0:
                raise ValueError("Negative tempo event tick.")
            if ev_micros <= 0:
                if ev_bpm > 0:
                    ev_micros = max(1, int(round(60_000_000.0 / ev_bpm)))
                else:
                    raise ValueError("Invalid tempo microseconds at index {}.".format(idx))
            if ev_bpm <= 0:
                ev_bpm = max(1, min(1000, int(round(60_000_000.0 / ev_micros))))
            tempo_changes.append({
                "tick": ev_tick,
                "micros": ev_micros,
                "bpm": ev_bpm,
            })

    initial_tempo = int(payload.get("initial_tempo", tempo))
    has_tempo_changes = bool(payload.get("has_tempo_changes", len(tempo_changes) > 1))

    return {
        "ticks_per_beat": ticks_per_beat,
        "tempo": tempo,
        "initial_tempo": initial_tempo,
        "has_tempo_changes": has_tempo_changes,
        "tempo_changes": tempo_changes,
        "time_numerator": numerator,
        "time_denominator": denominator,
        "song_name": str(payload.get("song_name", "Song")),
        "tracks": tracks,
    }


# --------------------------------------------------
# NOTE TIMING & QUANTIZATION
# --------------------------------------------------

def _round_half_up_ratio(numerator, denominator):
    """
    Exact integer half-up rounding of (numerator / denominator) for non-negative values.
    Matches Kotlin MidiQuantizer.roundHalfUpPositive bit-for-bit without float drift.
    """

    num = int(numerator)
    den = int(denominator)
    if num < 0 or den <= 0:
        raise ValueError("Invalid ratio for quantization: {}/{}.".format(num, den))
    return (2 * num + den) // (2 * den)


def _normalize_tempo_events(tempo_changes, fallback_bpm):
    fallback_bpm = max(1, min(1000, int(fallback_bpm)))
    fallback_micros = max(1, int(round(60_000_000.0 / fallback_bpm)))

    if not tempo_changes:
        return [{"tick": 0, "micros": fallback_micros, "bpm": fallback_bpm}]

    sorted_events = sorted(tempo_changes, key=lambda item: int(item["tick"]))
    collapsed_tick = []
    for ev in sorted_events:
        normalized = {
            "tick": int(ev["tick"]),
            "micros": int(ev["micros"]),
            "bpm": int(ev["bpm"]),
        }
        if collapsed_tick and collapsed_tick[-1]["tick"] == normalized["tick"]:
            collapsed_tick[-1] = normalized
        else:
            collapsed_tick.append(normalized)

    with_zero = []
    if collapsed_tick[0]["tick"] > 0:
        with_zero.append({"tick": 0, "micros": 500_000, "bpm": 120})
    with_zero.extend(collapsed_tick)

    deduped = []
    for ev in with_zero:
        if not deduped or deduped[-1]["micros"] != ev["micros"]:
            deduped.append(ev)
    return deduped


def _quantize_tick(
    tick,
    ticks_per_beat,
    minimum_note,
    target_tempo,
    tempo_segments,
    has_tempo_changes
):
    """
    Quantize an absolute MIDI tick onto MSM Composer's discrete grid step without
    pre-rounding ticks_per_beat / (minimum_note / 4) to an integer.
    """

    tick = int(tick)
    if tick < 0:
        raise ValueError("Negative note position detected.")

    if not has_tempo_changes or len(tempo_segments) <= 1:
        return _round_half_up_ratio(tick * minimum_note, 4 * ticks_per_beat)

    elapsed_micros_times_ppq = 0
    seg_count = len(tempo_segments)
    for idx, seg in enumerate(tempo_segments):
        seg_start = seg["tick"]
        if tick <= seg_start:
            break
        seg_end = min(tick, tempo_segments[idx + 1]["tick"]) if idx + 1 < seg_count else tick
        delta = seg_end - seg_start
        if delta > 0:
            elapsed_micros_times_ppq += delta * seg["micros"]

    return _round_half_up_ratio(
        elapsed_micros_times_ppq * int(target_tempo) * int(minimum_note),
        240_000_000 * int(ticks_per_beat)
    )


def _quantize_track_events(
    notes,
    msm_notes,
    written_pitches,
    ticks_per_beat,
    minimum_note,
    target_tempo,
    tempo_segments,
    has_tempo_changes
):
    """
    Quantize start/end endpoints monotonically and resolve post-quantization
    same-pitch overlaps or unison retriggers per MSM note code.
    """

    if len(notes) != len(msm_notes) or len(notes) != len(written_pitches):
        raise ValueError("Note list and converted pitch list sizes do not match.")

    by_msm_code = {}
    clamped_short_notes = 0

    for note, msm_code, written_pitch in zip(notes, msm_notes, written_pitches):
        start_tick = int(note["start_tick"])
        end_tick = int(note["end_tick"])
        if start_tick < 0 or end_tick <= start_tick:
            raise ValueError("Invalid note timing.")

        q_start = _quantize_tick(
            start_tick,
            ticks_per_beat,
            minimum_note,
            target_tempo,
            tempo_segments,
            has_tempo_changes
        )
        raw_q_end = _quantize_tick(
            end_tick,
            ticks_per_beat,
            minimum_note,
            target_tempo,
            tempo_segments,
            has_tempo_changes
        )
        if raw_q_end <= q_start:
            q_end = q_start + 1
            clamped_short_notes += 1
        else:
            q_end = raw_q_end

        by_msm_code.setdefault(int(msm_code), []).append({
            "msm_note": int(msm_code),
            "written_pitch": int(written_pitch),
            "q_start": q_start,
            "q_end": q_end,
        })

    deduped_unisons = 0
    truncated_overlaps = 0
    resolved = []

    for group in by_msm_code.values():
        group.sort(key=lambda item: (item["q_start"], item["q_end"]))
        merged = []
        for curr in group:
            if not merged:
                merged.append(curr)
                continue
            prev = merged[-1]
            if curr["q_start"] == prev["q_start"]:
                deduped_unisons += 1
                if curr["q_end"] > prev["q_end"]:
                    prev["q_end"] = curr["q_end"]
            else:
                if curr["q_start"] < prev["q_end"]:
                    truncated_overlaps += 1
                    prev["q_end"] = curr["q_start"]
                merged.append(curr)

        for item in merged:
            resolved.append({
                "msm_note": item["msm_note"],
                "written_pitch": item["written_pitch"],
                "time": item["q_start"],
                "length": item["q_end"] - item["q_start"],
            })

    resolved.sort(key=lambda item: (item["time"], item["msm_note"], item["length"]))

    return {
        "times": [item["time"] for item in resolved],
        "lengths": [item["length"] for item in resolved],
        "notes": [item["msm_note"] for item in resolved],
        "written_pitches": [item["written_pitch"] for item in resolved],
        "deduped_unisons": deduped_unisons,
        "truncated_overlaps": truncated_overlaps,
        "clamped_short_notes": clamped_short_notes,
    }


# --------------------------------------------------
# XML HELPERS
# --------------------------------------------------

def _add(parent, tag, key, value):
    return ET.SubElement(
        parent,
        tag,
        {
            "key": str(key),
            "value": str(value)
        }
    )


def _add_array(parent, key, values):
    element = ET.SubElement(
        parent,
        "INTARRAY",
        {"key": key}
    )

    element.text = "".join(
        "{},".format(int(value))
        for value in values
    )

    return element


def _format_volume(value):
    value = max(0.0, min(1.0, float(value)))
    return "{:.6f}".format(value)


# --------------------------------------------------
# MSM XML GENERATION
# --------------------------------------------------

def _build_msm_xml(midi_data, minimum_note, monster_data):
    """
    Build the MSM SFSOBJECT XML structure.

    This replaces the old Kotlin XML generation.
    """

    ticks_per_beat = midi_data["ticks_per_beat"]
    target_tempo = midi_data["tempo"]
    tempo_segments = _normalize_tempo_events(
        midi_data.get("tempo_changes", []),
        target_tempo
    )
    has_tempo_changes = bool(
        midi_data.get("has_tempo_changes", False) and len(tempo_segments) > 1
    )

    root = ET.Element(
        "SFSOBJECT",
        {"key": "root"}
    )

    islands = ET.SubElement(
        root,
        "SFSARRAY",
        {"key": "islands"}
    )

    island = ET.SubElement(
        islands,
        "SFSOBJECT",
        {"key": ""}
    )

    _add(island, "INT", "island", 11)

    monsters_array = ET.SubElement(
        island,
        "SFSARRAY",
        {"key": "monsters"}
    )

    song_name = ET.SubElement(
        island,
        "STRING",
        {"key": "name", "value": midi_data["song_name"]}
    )

    song = ET.SubElement(
        island,
        "SFSOBJECT",
        {"key": "song"}
    )

    _add(song, "INT", "key_sig", 0)
    _add(song, "INT", "tempo", midi_data["tempo"])
    _add(song, "INT", "time_denom", midi_data["time_denominator"])
    _add(song, "INT", "time_numerator", midi_data["time_numerator"])

    track_assignments = ET.SubElement(
        song,
        "SFSARRAY",
        {"key": "tracks"}
    )

    _add(song, "LONG", "user", "1 0")
    _add(island, "LONG", "user", "1 0")
    _add(island, "LONG", "user_island_id", "1 0")

    tracks_array = ET.SubElement(
        root,
        "SFSARRAY",
        {"key": "tracks"}
    )

    reports = []
    converted_count = 0

    for index, track in enumerate(midi_data["tracks"]):

        notes = track.get("notes", [])

        if not notes:
            continue

        monster_id, monster = _resolve_monster(
            track,
            monster_data
        )

        pitch_result = _convert_track_pitches(
            track,
            monster
        )

        user_monster_id = index + 1
        user_track_id = index + 2

        x = (
            monster.get("pos_x", 0)
            if track.get("pos_x") is None
            else int(track["pos_x"])
        )

        y = (
            monster.get("pos_y", 0)
            if track.get("pos_y") is None
            else int(track["pos_y"])
        )

        flip = (
            monster.get("flip", 0)
            if track.get("flip") is None
            else int(track["flip"])
        )

        muted = int(track.get("muted", 0))
        volume = _format_volume(track.get("volume", 1.0))

        # ------------------------------------------
        # MONSTER ENTRY
        # ------------------------------------------

        monster_object = ET.SubElement(
            monsters_array,
            "SFSOBJECT",
            {"key": ""}
        )

        _add(monster_object, "INT", "flip", flip)
        _add(monster_object, "INT", "monster", monster_id)
        _add(monster_object, "INT", "pos_x", x)
        _add(monster_object, "INT", "pos_y", y)
        _add(monster_object, "INT", "muted", muted)

        _add(
            monster_object,
            "LONG",
            "user_monster_id",
            "{} 0".format(user_monster_id)
        )

        _add(
            monster_object,
            "DOUBLE",
            "volume",
            volume
        )

        # ------------------------------------------
        # MONSTER-TO-TRACK ASSIGNMENT
        # ------------------------------------------

        assignment = ET.SubElement(
            track_assignments,
            "SFSOBJECT",
            {"key": ""}
        )

        _add(
            assignment,
            "LONG",
            "monster",
            "{} 0".format(user_monster_id)
        )

        _add(
            assignment,
            "LONG",
            "track",
            "{} 0".format(user_track_id)
        )

        # ------------------------------------------
        # NOTE TIMING & QUANTIZATION
        # ------------------------------------------

        quantized = _quantize_track_events(
            notes=notes,
            msm_notes=pitch_result["notes"],
            written_pitches=pitch_result["written_pitches"],
            ticks_per_beat=ticks_per_beat,
            minimum_note=minimum_note,
            target_tempo=target_tempo,
            tempo_segments=tempo_segments,
            has_tempo_changes=has_tempo_changes
        )

        note_times = quantized["times"]
        note_lengths = quantized["lengths"]
        converted_msm_notes = quantized["notes"]
        converted_written_pitches = quantized["written_pitches"]

        # ------------------------------------------
        # TRACK ENTRY
        # ------------------------------------------

        track_object = ET.SubElement(
            tracks_array,
            "SFSOBJECT",
            {"key": ""}
        )

        _add(track_object, "INT", "format", "2 0")

        _add_array(
            track_object,
            "lengths",
            note_lengths
        )

        ET.SubElement(
            track_object,
            "STRING",
            {
                "key": "name",
                "value": ""
            }
        )

        # Guard XML serialization so no written pitch outside 58..84 or unmapped MSM code
        # can ever be written to <INTARRAY key="notes">.
        for written_p, msm_code in zip(converted_written_pitches, converted_msm_notes):
            if written_p not in VALID_WRITTEN_PITCHES or msm_code not in VALID_MSM_NOTE_CODES:
                raise ValueError(
                    "Refusing to serialize out-of-range note (written={}, msm={}) on track '{}'.".format(
                        written_p,
                        msm_code,
                        track.get("name", "Track {}".format(index + 1))
                    )
                )

        _add_array(
            track_object,
            "notes",
            converted_msm_notes
        )

        _add_array(
            track_object,
            "times",
            note_times
        )

        _add(
            track_object,
            "LONG",
            "user",
            "1 0"
        )

        _add(
            track_object,
            "LONG",
            "user_track_id",
            "{} 0".format(user_track_id)
        )

        converted_count += 1

        reports.append({
            "track_index": index,
            "track_name": str(track.get("name", "Track {}".format(index + 1))),
            "monster_id": int(monster_id),
            "monster_name": str(monster.get("name", "Unknown")),
            "original_minimum_pitch": pitch_result["original_minimum"],
            "original_maximum_pitch": pitch_result["original_maximum"],
            "adjusted_minimum_pitch": pitch_result["adjusted_minimum"],
            "adjusted_maximum_pitch": pitch_result["adjusted_maximum"],
            "whole_track_shift": pitch_result["whole_track_shift"],
            "per_note_fallback": pitch_result["per_note_fallback"],
            "percussion_mode": pitch_result["percussion_mode"],
            "merged_percussion_slots": pitch_result.get("merged_percussion_slots", 0),
            "per_note_shifts": pitch_result["applied_shifts"],
            "deduped_unisons": quantized["deduped_unisons"],
            "truncated_overlaps": quantized["truncated_overlaps"],
            "clamped_short_notes": quantized["clamped_short_notes"],
            "quantized_note_count": len(note_times),
        })

    if converted_count == 0:
        raise ValueError(
            "No tracks were converted. The MIDI contains no playable notes."
        )

    # Reject assignments referring to missing or empty tracks.
    for index, track in enumerate(midi_data["tracks"]):

        if track.get("monster_id") is not None:
            if not track.get("notes"):
                raise ValueError(
                    "Monster assignment refers to an empty MIDI track: {}."
                    .format(index)
                )

    ET.SubElement(
        root,
        "INT",
        {
            "key": "versionCode",
            "value": "3"
        }
    )

    # ElementTree builds the same SFS structure while safely
    # escaping song names and other XML attribute values.
    ET.indent(root, space="\t", level=0)

    xml_body = ET.tostring(
        root,
        encoding="utf-8",
        short_empty_elements=True
    )

    xml_data = b'<?xml version="1.0"?>\n' + xml_body

    return xml_data, reports


# --------------------------------------------------
# PYTHON MIDI DATA -> MSM
# --------------------------------------------------

def convert_midi_data_to_msm(
    midi_json,
    output_path,
    minimum_note=8,
    write_xml=False
):
    """
    Convert Android's parsed MIDI data into an MSM file.

    Args:
        midi_json:
            JSON string containing the parsed MIDI information,
            including each track's notes and approved monster ID.

        output_path:
            Destination MSM file path.

        minimum_note:
            Note division: 8, 16, or 32.

        write_xml:
            Also write an uncompressed XML sidecar file.

    Returns:
        JSON string containing conversion details and track reports.
    """

    if not output_path:
        raise ValueError("An output MSM path is required.")

    try:
        payload = (
            json.loads(midi_json)
            if isinstance(midi_json, str)
            else midi_json
        )
    except Exception as exc:
        raise ValueError(
            "Could not read the Android MIDI conversion data: {}".format(
                exc
            )
        )

    midi_data = _validate_midi_payload(
        payload,
        int(minimum_note)
    )

    os.makedirs(
        os.path.dirname(os.path.abspath(output_path)),
        exist_ok=True
    )

    with _CONVERSION_LOCK:

        monster_data = load_monster_data()

        xml_data, reports = _build_msm_xml(
            midi_data,
            int(minimum_note),
            monster_data
        )

        if write_xml:
            xml_path = (
                os.path.splitext(output_path)[0] + ".xml"
            )

            with open(xml_path, "wb") as file:
                file.write(xml_data)

        compressed_data = lz4.block.compress(
            xml_data + b"\0",
            compression=9,
            mode="high_compression",
            store_size=False
        )

        with open(output_path, "wb") as file:
            file.write(compressed_data)

        if not os.path.isfile(output_path):
            raise RuntimeError(
                "Python did not create the MSM output file."
            )

        if os.path.getsize(output_path) == 0:
            raise RuntimeError(
                "Python generated an empty MSM file."
            )

    warnings = []

    tempo_segments = _normalize_tempo_events(
        midi_data.get("tempo_changes", []),
        midi_data["tempo"]
    )
    if midi_data.get("has_tempo_changes", False) and len(tempo_segments) > 1:
        bpms = [seg["bpm"] for seg in tempo_segments]
        warnings.append(
            "MIDI contains {} tempo segments ({}-{} BPM). MSM Composer supports only one song tempo, "
            "so notes were mapped in real time to {} BPM.".format(
                len(tempo_segments),
                min(bpms),
                max(bpms),
                midi_data["tempo"]
            )
        )

    for report in reports:

        if report["per_note_fallback"]:
            warnings.append(
                "Track '{}': no single octave shift could fit every note. "
                "Some notes were folded individually by octave, so the "
                "intervals between notes may change.".format(
                    report["track_name"]
                )
            )
        if report.get("merged_percussion_slots", 0) > 0:
            warnings.append(
                "Track '{}': {} extended GM drum sub-group(s) share a Composer percussion note slot.".format(
                    report["track_name"],
                    report["merged_percussion_slots"]
                )
            )
        if report.get("truncated_overlaps", 0) > 0 or report.get("deduped_unisons", 0) > 0:
            warnings.append(
                "Track '{}': resolved {} same-pitch overlap(s) and {} duplicate unison trigger(s) at 1/{} resolution.".format(
                    report["track_name"],
                    report.get("truncated_overlaps", 0),
                    report.get("deduped_unisons", 0),
                    int(minimum_note)
                )
            )

    return json.dumps({
        "success": True,
        "output_path": output_path,
        "minimum_note": int(minimum_note),
        "target_tempo": midi_data["tempo"],
        "converted_tracks": len(reports),
        "warnings": warnings,
        "tracks": reports
    })


# --------------------------------------------------
# LEGACY FILE-BASED MIDI -> MSM
# --------------------------------------------------

def convert_midi_to_msm(
    input_path,
    output_path,
    tempo=None,
    division=None,
    min_note=None,
    write_xml=False
):
    """
    Legacy file-based MIDI-to-MSM conversion.

    The Android app now uses convert_midi_data_to_msm()
    so its approved monster assignments and parsed tracks
    are preserved.
    """

    if not input_path or not os.path.isfile(input_path):
        raise FileNotFoundError(
            "MIDI file not found: {}".format(input_path)
        )

    if not output_path:
        raise ValueError("An output MSM path is required.")

    if tempo is not None and tempo <= 0:
        raise ValueError("Tempo must be greater than zero.")

    if division is not None and division <= 0:
        raise ValueError("Division must be greater than zero.")

    if min_note is not None and min_note not in (8, 16, 32):
        raise ValueError("Minimum note must be 8, 16, or 32.")

    os.makedirs(
        os.path.dirname(os.path.abspath(output_path)),
        exist_ok=True
    )

    with _CONVERSION_LOCK:

        engine = _load_midi_to_msm_engine()

        result = engine.convert_midi_to_msm(
            input_path,
            output_path,
            tempo,
            division,
            min_note,
            write_xml
        )

    if not os.path.isfile(output_path):
        raise RuntimeError(
            "MIDI-to-MSM conversion did not create an output file."
        )

    if os.path.getsize(output_path) == 0:
        raise RuntimeError(
            "The generated MSM file is empty."
        )

    return result or output_path


# --------------------------------------------------
# MSM -> MIDI
# --------------------------------------------------

def convert_msm_to_midi(
    input_path,
    output_path,
    min_note=8,
    division=None,
    skip_time_signature=False,
    tempo=None
):
    """
    Convert an MSM composition into a MIDI file.
    """

    if not input_path or not os.path.isfile(input_path):
        raise FileNotFoundError(
            "MSM file not found: {}".format(input_path)
        )

    if not output_path:
        raise ValueError("An output MIDI path is required.")

    if min_note not in (8, 16, 32):
        raise ValueError("Minimum note must be 8, 16, or 32.")

    if division is not None and division <= 0:
        raise ValueError("Division must be greater than zero.")

    if tempo is not None and tempo <= 0:
        raise ValueError("Tempo must be greater than zero.")

    os.makedirs(
        os.path.dirname(os.path.abspath(output_path)),
        exist_ok=True
    )

    with _CONVERSION_LOCK:

        engine = _load_msm_to_midi_engine()

        result = engine.convert_msm_to_midi(
            input_path,
            output_path,
            min_note,
            division,
            skip_time_signature,
            tempo
        )

    if not os.path.isfile(output_path):
        raise RuntimeError(
            "MSM-to-MIDI conversion did not create a MIDI file."
        )

    if os.path.getsize(output_path) == 0:
        raise RuntimeError(
            "The generated MIDI file is empty."
        )

    return result or output_path


# --------------------------------------------------
# CONVERTER INFORMATION
# --------------------------------------------------

def get_converter_info():
    return {
        "name": "MSM Unified Converter",
        "version": "2.0.0",
        "midi_to_msm": True,
        "parsed_midi_to_msm": True,
        "msm_to_midi": True,
        "monster_database": os.path.isfile(MONSTER_DATA_PATH),
        "architecture": "Python conversion engine with Android MIDI data bridge"
    }
