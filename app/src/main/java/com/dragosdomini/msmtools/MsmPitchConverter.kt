package com.cyndyrfyrestudios.msmcmt

/**
 * Pitch conversion bridge between the MSM converter and
 * the verified pitch_segments monster database.
 *
 * Enforces whole-track consistent octave shifts by default
 * so melodic intervals are preserved and silent per-note
 * octave folding is eliminated.
 */
object MsmPitchConverter {

    private val msmNoteMap = mapOf(
        58 to 31,
        59 to 28,
        60 to 32,
        61 to 33,
        62 to 36,
        63 to 37,
        64 to 40,
        65 to 44,
        66 to 45,
        67 to 48,
        68 to 49,
        69 to 52,
        70 to 53,
        71 to 56,
        72 to 60,
        73 to 61,
        74 to 64,
        75 to 65,
        76 to 68,
        77 to 72,
        78 to 73,
        79 to 76,
        80 to 77,
        81 to 80,
        82 to 81,
        83 to 84,
        84 to 85
    )

    data class ConvertedNote(
        val originalPitch: Int,
        val soundingPitch: Int,
        val storedPitch: Int,
        val msmNoteValue: Int,
        val offset: Int,
        val octaveShift: Int,
        val adjusted: Boolean
    )

    data class ConversionResult(
        val success: Boolean,
        val monsterId: Int,
        val monsterName: String,
        val octaveShift: Int,
        val convertedNotes: List<ConvertedNote>,
        val failedNotes: List<Int>,
        val message: String
    )

    /**
     * Analyze and convert all notes using one consistent octave shift.
     *
     * Percussion monsters are mapped rhythmically without melodic octave folding.
     */
    fun convertTrack(
        monsterId: Int,
        midiPitches: List<Int>,
        allowOctaveAdjustment: Boolean = true,
        allowPerNoteFolding: Boolean = false
    ): ConversionResult {
        val monster = MonsterMapping.getMonster(monsterId.toString())
            ?: return failure(
                monsterId,
                "Monster ID $monsterId was not found."
            )

        if (midiPitches.isEmpty()) {
            return failure(monsterId, "The MIDI track contains no notes.")
        }

        if (midiPitches.any { it !in 0..127 }) {
            return failure(monsterId, "The track contains invalid MIDI pitches.")
        }

        if (monster.role == MonsterRole.PERCUSSION) {
            val analysis = MonsterMapping.analyzeCompatibility(monster, midiPitches)
            if (!analysis.accommodatesEntireTrack) {
                val invalidDrumNotes = midiPitches.filter { MonsterMapping.mapPercussionPitch(it) == null }
                return ConversionResult(
                    success = false,
                    monsterId = monsterId,
                    monsterName = monster.name,
                    octaveShift = 0,
                    convertedNotes = emptyList(),
                    failedNotes = invalidDrumNotes,
                    message = analysis.explanation
                )
            }

            val converted = midiPitches.map { original ->
                val stored = MonsterMapping.mapPercussionPitch(original)!!
                val msmValue = msmNoteMap.getValue(stored)
                ConvertedNote(
                    originalPitch = original,
                    soundingPitch = original,
                    storedPitch = stored,
                    msmNoteValue = msmValue,
                    offset = 0,
                    octaveShift = 0,
                    adjusted = stored != original
                )
            }
            return ConversionResult(
                success = true,
                monsterId = monsterId,
                monsterName = monster.name,
                octaveShift = 0,
                convertedNotes = converted,
                failedNotes = emptyList(),
                message = analysis.explanation
            )
        }

        if (!monster.hasPitchData) {
            return failure(
                monsterId,
                "${monster.name} does not have a verified MSM Composer pitch range."
            )
        }

        val analysis = MonsterMapping.analyzeCompatibility(
            monster,
            midiPitches
        )

        if (!allowOctaveAdjustment &&
            analysis.status != CompatibilityStatus.FULL_MATCH
        ) {
            return failure(
                monsterId,
                "The selected monster cannot accommodate the entire track without octave adjustment."
            )
        }

        if (!analysis.accommodatesEntireTrack && !allowPerNoteFolding) {
            return ConversionResult(
                success = false,
                monsterId = monsterId,
                monsterName = monster.name,
                octaveShift = analysis.octaveShift,
                convertedNotes = emptyList(),
                failedNotes = midiPitches.filter { pitch ->
                    val adjusted = pitch + analysis.octaveShift
                    MonsterMapping.soundingToStoredPitch(
                        monster,
                        adjusted
                    ) == null
                },
                message = analysis.explanation
            )
        }

        val converted = mutableListOf<ConvertedNote>()
        val failed = mutableListOf<Int>()

        midiPitches.forEach { original ->
            val adjusted = original + analysis.octaveShift
            var sounding = adjusted
            var stored = MonsterMapping.soundingToStoredPitch(monster, sounding)
            var offset = 0

            if (stored != null) {
                val segment = MonsterMapping.findSegment(monster, sounding)
                offset = segment?.offset ?: 0
            } else if (allowPerNoteFolding) {
                val nearest = MonsterMapping.nearestPlayablePitch(monster, adjusted)
                if (nearest != null) {
                    sounding = nearest.adjustedPitch
                    stored = nearest.storedPitch
                    offset = nearest.offset
                }
            }

            val msmValue = stored?.let { msmNoteMap[it] }
            if (stored == null || msmValue == null) {
                failed.add(original)
            } else {
                converted.add(
                    ConvertedNote(
                        originalPitch = original,
                        soundingPitch = sounding,
                        storedPitch = stored,
                        msmNoteValue = msmValue,
                        offset = offset,
                        octaveShift = analysis.octaveShift,
                        adjusted = sounding != original
                    )
                )
            }
        }

        val success = failed.isEmpty()

        return ConversionResult(
            success = success,
            monsterId = monsterId,
            monsterName = monster.name,
            octaveShift = analysis.octaveShift,
            convertedNotes = converted,
            failedNotes = failed,
            message = if (success) {
                "All ${converted.size} notes converted successfully."
            } else {
                "${failed.size} notes could not be converted."
            }
        )
    }

    private fun failure(
        monsterId: Int,
        message: String
    ) = ConversionResult(
        success = false,
        monsterId = monsterId,
        monsterName = "",
        octaveShift = 0,
        convertedNotes = emptyList(),
        failedNotes = emptyList(),
        message = message
    )
}
