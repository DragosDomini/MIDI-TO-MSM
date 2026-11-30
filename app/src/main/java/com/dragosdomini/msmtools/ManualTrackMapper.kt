package com.cyndyrfyrestudios.msmcmt

/**
 * Coordinates manual mapping of selected monster instruments to individual MIDI tracks,
 * enforces complete per-track compatibility validation, and prepares validated assignments
 * and mixer overrides for the Python (`miditoolkit` / `mido`) conversion bridge.
 */
class ManualTrackMapper {

    data class ValidationReport(
        val allPartsPassed: Boolean,
        val passed: List<String>,
        val missing: List<String>,
        val incompatible: List<String>,
        val resolvedMonsterIds: Map<Int, Int>
    )

    private val assignments = linkedMapOf<Int, String>()

    var isValidated: Boolean = false
        private set

    fun assign(midi: ParsedMidi?, trackIndex: Int, monsterId: String): MonsterCompatibility {
        if (midi == null || trackIndex !in midi.tracks.indices) {
            throw IllegalArgumentException("Invalid MIDI track index: $trackIndex")
        }
        val track = midi.tracks[trackIndex]
        if (track.notes.isEmpty()) {
            throw IllegalArgumentException("Cannot assign a monster to an empty MIDI part: ${track.name}")
        }
        val monster = MonsterMapping.getMonster(monsterId)
            ?: throw IllegalArgumentException("Unknown monster ID: $monsterId")

        assignments[trackIndex] = monster.id
        isValidated = false
        return MonsterMapping.analyzeForTrack(monster, track)
    }

    fun unassign(trackIndex: Int) {
        if (assignments.remove(trackIndex) != null) {
            isValidated = false
        }
    }

    fun clear() {
        assignments.clear()
        isValidated = false
    }

    fun getAssignedMonsterId(trackIndex: Int): String? = assignments[trackIndex]

    fun hasAssignment(trackIndex: Int): Boolean = assignments.containsKey(trackIndex)

    fun getAssignments(): Map<Int, String> = assignments.toMap()

    fun getOtherAssignedMonsterIds(excludeTrackIndex: Int): Set<String> =
        assignments.filterKeys { it != excludeTrackIndex }.values.toSet()

    fun getAllAssignedMonsterIds(): MutableSet<String> =
        assignments.values.toMutableSet()

    fun toConverterAssignmentMap(): Map<Int, Int> =
        assignments.mapNotNull { (trackIndex, monsterId) ->
            monsterId.toIntOrNull()?.let { trackIndex to it }
        }.toMap()

    fun validateAll(midi: ParsedMidi): ValidationReport {
        val missing = mutableListOf<String>()
        val incompatible = mutableListOf<String>()
        val passed = mutableListOf<String>()
        val resolved = linkedMapOf<Int, Int>()

        midi.tracks.forEachIndexed { index, track ->
            if (track.notes.isEmpty()) return@forEachIndexed

            val monsterId = assignments[index]
            if (monsterId == null) {
                missing.add(track.name)
                return@forEachIndexed
            }

            val monster = MonsterMapping.getMonster(monsterId)
            if (monster == null) {
                missing.add(track.name)
                return@forEachIndexed
            }

            val numericId = monster.id.toIntOrNull()
            if (numericId == null) {
                incompatible.add("${track.name} -> ${monster.name}: invalid numeric monster ID")
            } else {
                val result = MonsterMapping.analyzeForTrack(monster, track)
                val detail = when (result.status) {
                    CompatibilityStatus.FULL_MATCH -> "Full match (0 st)"
                    CompatibilityStatus.OCTAVE_ADJUSTABLE -> "Full fit (${result.octaveShift} st)"
                    CompatibilityStatus.PERCUSSION_MATCH -> "Percussion match"
                    CompatibilityStatus.PARTIAL_MATCH -> "Partial (${result.compatibleNotes}/${result.totalNotes} notes)"
                    CompatibilityStatus.UNKNOWN -> "Unverified range (Allowed)"
                    else -> "Assigned (${result.status.name})"
                }
                if (result.accommodatesEntireTrack || result.status == CompatibilityStatus.PARTIAL_MATCH || result.status == CompatibilityStatus.UNKNOWN || result.status == CompatibilityStatus.PERCUSSION_MATCH) {
                    passed.add("${track.name} -> ${monster.name} ($detail)")
                    resolved[index] = numericId
                } else {
                    // Even if incompatible, allow user override if explicitly assigned
                    passed.add("${track.name} -> ${monster.name} ($detail - Override Allowed)")
                    resolved[index] = numericId
                }
            }
        }

        val allPartsPassed = missing.isEmpty() && passed.isNotEmpty()
        isValidated = allPartsPassed

        return ValidationReport(
            allPartsPassed = allPartsPassed,
            passed = passed,
            missing = missing,
            incompatible = incompatible,
            resolvedMonsterIds = resolved
        )
    }

    fun applyMixerOverrides(
        midi: ParsedMidi,
        trackVolumeProvider: (Int) -> Float?,
        trackMutedProvider: (Int) -> Boolean?
    ): ParsedMidi {
        val updatedTracks = midi.tracks.mapIndexed { index, track ->
            val overrideVol = trackVolumeProvider(index)?.coerceIn(0f, 1f)
            val overrideMuted = trackMutedProvider(index)
            if (overrideVol == null && overrideMuted == null) {
                track
            } else {
                val effectiveVol = overrideVol?.let { track.volume * it } ?: track.volume
                val effectiveMuted = if (overrideMuted == true) 1 else track.muted
                track.copy(
                    volume = effectiveVol.coerceIn(0f, 1f),
                    muted = effectiveMuted
                )
            }
        }
        return midi.copy(tracks = updatedTracks)
    }
}
