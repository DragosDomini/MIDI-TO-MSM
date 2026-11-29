package com.cyndyrfyrestudios.msmcmt

import android.content.Context
import org.json.JSONObject
import kotlin.math.abs

enum class MonsterRole {
    MELODIC,
    PITCHED_PERCUSSION,
    PERCUSSION;

    companion object {
        fun fromJson(
            raw: String?,
            midiBankMsb: Int,
            hasPitchSegments: Boolean
        ): MonsterRole {
            return when (raw?.trim()?.lowercase()) {
                "melodic" -> MELODIC
                "pitched_percussion" -> PITCHED_PERCUSSION
                "percussion" -> PERCUSSION
                else -> {
                    if (!hasPitchSegments && midiBankMsb in 122..127) {
                        PERCUSSION
                    } else if (hasPitchSegments && midiBankMsb in 122..127) {
                        PITCHED_PERCUSSION
                    } else {
                        MELODIC
                    }
                }
            }
        }
    }
}

data class PitchSegment(
    val minPitch: Int,
    val maxPitch: Int,
    val offset: Int
) {
    init {
        require(minPitch in 0..127)
        require(maxPitch in minPitch..127)
        require(offset in -48..48)
    }

    fun contains(pitch: Int): Boolean =
        pitch in minPitch..maxPitch
}

data class Monster(
    val id: String,
    val name: String,
    val posX: Int,
    val posY: Int,
    val flip: Int,
    val midiProgram: Int,
    val midiBankSelectMsb: Int,
    val pitchSegments: List<PitchSegment> = emptyList(),
    val role: MonsterRole = MonsterRole.MELODIC,
    val instrumentFamily: String = "",
    val pitchVerified: Boolean = pitchSegments.isNotEmpty()
) {
    val hasPitchData: Boolean
        get() = pitchSegments.isNotEmpty() && pitchVerified

    val isPercussion: Boolean
        get() = role == MonsterRole.PERCUSSION
}

enum class CompatibilityStatus {
    FULL_MATCH,
    OCTAVE_ADJUSTABLE,
    PARTIAL_MATCH,
    PERCUSSION_MATCH,
    INCOMPATIBLE,
    UNKNOWN
}

data class PitchAdjustment(
    val originalPitch: Int,
    val adjustedPitch: Int,
    val storedPitch: Int,
    val offset: Int,
    val octaveShift: Int
)

data class MonsterCompatibility(
    val monster: Monster,
    val status: CompatibilityStatus,
    val totalNotes: Int,
    val compatibleNotes: Int,
    val incompatibleNotes: Int,
    val minimumInputPitch: Int,
    val maximumInputPitch: Int,
    val octaveShift: Int,
    val adjustments: List<PitchAdjustment>,
    val explanation: String,
    val instrumentSuitability: Int = 0,
    val instrumentMatchReason: String = ""
) {
    val accommodatesEntireTrack: Boolean
        get() = totalNotes > 0 &&
            compatibleNotes == totalNotes &&
            incompatibleNotes == 0 &&
            status != CompatibilityStatus.UNKNOWN &&
            status != CompatibilityStatus.INCOMPATIBLE
}

object MonsterMapping {

    private val monsters = mutableMapOf<String, Monster>()

    /*
     * These are the exact written MIDI pitches supported
     * by the MSM Composer note conversion table.
     *
     * Do not accept arbitrary MIDI values as valid MSM notes.
     */
    private val validMsmPitches = (58..84).toSet()

    /*
     * Whole-track octave shifts.
     *
     * Smallest adjustment is always preferred.
     * Negative shifts win ties.
     *
     * This matches the Python converter.
     */
    private val octaveShifts = (-144..144 step 12)
        .sortedWith(
            compareBy<Int> { abs(it) }
                .thenBy { it }
        )

    private val percussionNameKeywords = listOf(
        "drum", "perc", "kit", "snare", "kick", "bass drum",
        "cymbal", "hi-hat", "hihat", "crash", "ride",
        "tom", "conga", "bongo", "tambourine", "shaker",
        "beatbox", "clap", "rimshot", "timbale", "cowbell"
    )

    /*
     * Canonical General MIDI percussion (35..87) -> Composer written note slot (58..84).
     * Preserves distinct core drum voices (Kick, Rimshot, Acoustic/Electric Snare, Clap,
     * Toms, Closed/Pedal/Open Hi-Hat, Crash/Ride/Bell Cymbals, Hand Drums, Aux Percussion)
     * across Composer's 27 valid note slots with zero melodic octave transposition.
     * Notes outside 35..87 (e.g. non-GM FX/metronome cues 27..34 or <27 / >87)
     * cannot be represented faithfully and are rejected as incompatible.
     */
    private val percussionGmToWritten = mapOf(
        35 to 58, // Acoustic Bass Drum
        36 to 59, // Bass Drum 1
        37 to 60, // Side Stick / Rimshot
        38 to 61, // Acoustic Snare
        39 to 62, // Hand Clap
        40 to 63, // Electric Snare
        41 to 64, // Low Floor Tom
        43 to 64, // High Floor Tom
        42 to 65, // Closed Hi-Hat
        44 to 66, // Pedal Hi-Hat
        46 to 67, // Open Hi-Hat
        45 to 68, // Low Tom
        47 to 68, // Low-Mid Tom
        48 to 69, // Hi-Mid Tom
        50 to 69, // High Tom
        49 to 70, // Crash Cymbal 1
        52 to 71, // Chinese Cymbal
        55 to 71, // Splash Cymbal
        57 to 71, // Crash Cymbal 2
        51 to 72, // Ride Cymbal 1
        59 to 72, // Ride Cymbal 2
        53 to 73, // Ride Bell
        54 to 74, // Tambourine
        56 to 75, // Cowbell
        60 to 76, // Hi Bongo
        61 to 76, // Low Bongo
        62 to 77, // Mute Hi Conga
        63 to 77, // Open Hi Conga
        64 to 78, // Low Conga
        65 to 79, // High Timbale
        66 to 79, // Low Timbale
        67 to 80, // High Agogo
        68 to 80, // Low Agogo
        69 to 81, // Cabasa
        70 to 81, // Maracas
        82 to 81, // Shaker
        75 to 82, // Claves
        76 to 82, // Hi Wood Block
        77 to 82, // Low Wood Block
        85 to 82, // Castanets
        73 to 83, // Short Guiro
        74 to 83, // Long Guiro
        78 to 83, // Mute Cuica
        79 to 83, // Open Cuica
        86 to 83, // Mute Surdo
        87 to 83, // Open Surdo
        58 to 84, // Vibraslap
        71 to 84, // Short Whistle
        72 to 84, // Long Whistle
        80 to 84, // Mute Triangle
        81 to 84, // Open Triangle
        83 to 84, // Jingle Bell
        84 to 84  // Belltree
    )

    fun mapPercussionPitch(midiPitch: Int): Int? =
        percussionGmToWritten[midiPitch]

    // --------------------------------------------------
    // DATABASE LOADING
    // --------------------------------------------------

    fun load(context: Context): List<Monster> {
        val json = context.assets.open("mdata.json")
            .bufferedReader()
            .use { it.readText() }

        return loadFromJson(json)
    }

    @Synchronized
    fun loadFromJson(json: String): List<Monster> {
        val root = JSONObject(json)
        val loaded = mutableMapOf<String, Monster>()

        val keys = root.keys()

        while (keys.hasNext()) {
            val id = keys.next()
            val item = root.optJSONObject(id) ?: continue

            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue

            val segments = parsePitchSegments(item)
            val bankMsb = item.optInt("midi_bank_select_msb", 0)
            val role = MonsterRole.fromJson(
                raw = if (item.has("role")) item.optString("role") else null,
                midiBankMsb = bankMsb,
                hasPitchSegments = segments.isNotEmpty()
            )
            val pitchVerified = if (item.has("pitch_verified")) {
                item.optBoolean("pitch_verified", segments.isNotEmpty())
            } else {
                segments.isNotEmpty()
            }
            val instrumentFamily = item.optString("instrument_family", "").trim().lowercase()

            val monster = Monster(
                id = id,
                name = name,
                posX = item.optInt("pos_x", 0),
                posY = item.optInt("pos_y", 0),
                flip = item.optInt("flip", 0),
                midiProgram = item.optInt("midi_program", 0),
                midiBankSelectMsb = bankMsb,
                pitchSegments = segments,
                role = role,
                instrumentFamily = instrumentFamily,
                pitchVerified = pitchVerified && segments.isNotEmpty()
            )

            loaded[id] = monster
        }

        synchronized(monsters) {
            monsters.clear()
            monsters.putAll(loaded)
        }

        return loaded.values.sortedBy { it.name }
    }

    // --------------------------------------------------
    // PITCH SEGMENT PARSING
    // --------------------------------------------------

    private fun parsePitchSegments(
        item: JSONObject
    ): List<PitchSegment> {
        if (!item.has("pitch_segments")) {
            return emptyList()
        }

        val array = item.optJSONArray("pitch_segments")
            ?: throw IllegalArgumentException(
                "pitch_segments must be an array."
            )

        val result = mutableListOf<PitchSegment>()

        for (i in 0 until array.length()) {
            val segment = array.optJSONArray(i)
                ?: throw IllegalArgumentException(
                    "Invalid pitch segment at index $i."
                )

            if (segment.length() != 3) {
                throw IllegalArgumentException(
                    "Pitch segment must contain exactly three values."
                )
            }

            for (position in 0..2) {
                val value = segment.opt(position)

                if (value !is Number ||
                    value.toDouble() != value.toInt().toDouble()
                ) {
                    throw IllegalArgumentException(
                        "Pitch segment values must be integers."
                    )
                }
            }

            val min = segment.getInt(0)
            val max = segment.getInt(1)
            val offset = segment.getInt(2)

            val parsed = PitchSegment(
                minPitch = min,
                maxPitch = max,
                offset = offset
            )

            require((parsed.minPitch - parsed.offset) in validMsmPitches) {
                "Pitch segment low bound does not map into valid MSM notes (58..84)."
            }
            require((parsed.maxPitch - parsed.offset) in validMsmPitches) {
                "Pitch segment high bound does not map into valid MSM notes (58..84)."
            }

            result.add(parsed)
        }

        if (result.isEmpty()) {
            throw IllegalArgumentException(
                "Pitch segment list cannot be empty."
            )
        }

        /*
         * Preserve database order.
         *
         * Some monster ranges overlap. Their first matching
         * segment must remain consistent with Python.
         */
        return result
    }

    // --------------------------------------------------
    // MONSTER LOOKUPS
    // --------------------------------------------------

    fun getAllMonsters(): List<Monster> =
        synchronized(monsters) {
            monsters.values.sortedBy { it.name }
        }

    fun getMonster(id: String): Monster? =
        synchronized(monsters) {
            monsters[id]
        }

    fun getMonsterByName(name: String): Monster? =
        synchronized(monsters) {
            monsters.values.firstOrNull {
                it.name.equals(name, ignoreCase = true)
            }
        }

    // --------------------------------------------------
    // PITCH SEGMENT LOOKUP
    // --------------------------------------------------

    fun findSegment(
        monster: Monster,
        soundingPitch: Int
    ): PitchSegment? {
        if (soundingPitch !in 0..127) {
            return null
        }

        return monster.pitchSegments.firstOrNull {
            it.contains(soundingPitch)
        }
    }

    // --------------------------------------------------
    // SOUNDING PITCH -> STORED MSM PITCH
    // --------------------------------------------------

    fun soundingToStoredPitch(
        monster: Monster,
        soundingPitch: Int
    ): Int? {
        val segment = findSegment(
            monster,
            soundingPitch
        ) ?: return null

        /*
         * IMPORTANT:
         *
         * Python uses:
         * stored = sounding - offset
         *
         * Kotlin must use the same calculation.
         */
        val stored = soundingPitch - segment.offset

        return stored.takeIf {
            it in validMsmPitches
        }
    }

    // --------------------------------------------------
    // TRACK ROLE DETECTION
    // --------------------------------------------------

    fun isPercussionTrack(track: MidiTrackData): Boolean {
        if (track.isPercussion || track.channel == 9) {
            return true
        }
        val bankMsb = track.bankMsb
        if (bankMsb == 120 || bankMsb in 122..128) {
            return true
        }
        // Only consult track-name keywords when MIDI program is unspecified (-1)
        // or a GM rhythmic/percussive timbre (115..119), never overriding explicit melodic programs.
        if (track.program == -1 || track.program in 115..119) {
            val lowerName = track.name.lowercase()
            if (percussionNameKeywords.any { lowerName.contains(it) }) {
                return true
            }
        }
        return false
    }

    // --------------------------------------------------
    // TRACK COMPATIBILITY (PITCH-ONLY / LOW-LEVEL)
    // --------------------------------------------------

    fun analyzeCompatibility(
        monster: Monster,
        pitches: List<Int>
    ): MonsterCompatibility {
        if (pitches.isEmpty()) {
            return MonsterCompatibility(
                monster = monster,
                status = CompatibilityStatus.UNKNOWN,
                totalNotes = 0,
                compatibleNotes = 0,
                incompatibleNotes = 0,
                minimumInputPitch = 0,
                maximumInputPitch = 0,
                octaveShift = 0,
                adjustments = emptyList(),
                explanation = "No MIDI notes were found."
            )
        }

        require(pitches.all { it in 0..127 }) {
            "MIDI pitches must be between 0 and 127."
        }

        if (monster.role == MonsterRole.PERCUSSION) {
            return analyzePercussionPitches(monster, pitches, instrumentSuitability = 0, instrumentMatchReason = "")
        }

        if (!monster.hasPitchData) {
            return MonsterCompatibility(
                monster = monster,
                status = CompatibilityStatus.UNKNOWN,
                totalNotes = pitches.size,
                compatibleNotes = 0,
                incompatibleNotes = pitches.size,
                minimumInputPitch = pitches.minOrNull() ?: 0,
                maximumInputPitch = pitches.maxOrNull() ?: 0,
                octaveShift = 0,
                adjustments = emptyList(),
                explanation = "Verified pitch range data is unavailable for this monster."
            )
        }

        val evaluations = octaveShifts.map { shift ->
            evaluateShift(
                monster,
                pitches,
                shift
            )
        }

        /*
         * Prefer:
         *
         * 1. All notes accommodated.
         * 2. Greatest number of accommodated notes.
         * 3. Smallest octave adjustment.
         * 4. Negative adjustment when tied.
         */
        return evaluations.maxWithOrNull(
            compareBy<MonsterCompatibility> {
                it.compatibleNotes
            }.thenBy {
                -abs(it.octaveShift)
            }.thenBy {
                -it.octaveShift
            }
        )!!
    }

    // --------------------------------------------------
    // TRACK-AWARE COMPATIBILITY (ROLE + INSTRUMENT + PITCH)
    // --------------------------------------------------

    fun analyzeForTrack(
        monster: Monster,
        track: MidiTrackData
    ): MonsterCompatibility {
        val pitches = track.notes.map { it.pitch }
        val percussionTrack = isPercussionTrack(track)

        if (pitches.isEmpty()) {
            return analyzeCompatibility(monster, pitches)
        }

        if (percussionTrack) {
            return evaluatePercussionForTrack(monster, track, pitches)
        }

        // Melodic track
        if (monster.role == MonsterRole.PERCUSSION) {
            return MonsterCompatibility(
                monster = monster,
                status = CompatibilityStatus.INCOMPATIBLE,
                totalNotes = pitches.size,
                compatibleNotes = 0,
                incompatibleNotes = pitches.size,
                minimumInputPitch = pitches.minOrNull() ?: 0,
                maximumInputPitch = pitches.maxOrNull() ?: 0,
                octaveShift = 0,
                adjustments = emptyList(),
                explanation = "Percussion monsters are reserved for drum and percussion parts.",
                instrumentSuitability = -100,
                instrumentMatchReason = "Percussion monster on melodic part"
            )
        }

        val pitchResult = analyzeCompatibility(monster, pitches)
        val (suitability, reason) = scoreMelodicInstrumentSuitability(monster, track)

        return pitchResult.copy(
            instrumentSuitability = suitability,
            instrumentMatchReason = reason
        )
    }

    private fun analyzePercussionPitches(
        monster: Monster,
        pitches: List<Int>,
        instrumentSuitability: Int,
        instrumentMatchReason: String
    ): MonsterCompatibility {
        val minPitch = pitches.minOrNull() ?: 0
        val maxPitch = pitches.maxOrNull() ?: 0

        val adjustments = mutableListOf<PitchAdjustment>()
        val unmappedPitches = mutableSetOf<Int>()

        pitches.forEach { original ->
            val written = mapPercussionPitch(original)
            if (written != null && written in validMsmPitches) {
                adjustments.add(
                    PitchAdjustment(
                        originalPitch = original,
                        adjustedPitch = written,
                        storedPitch = written,
                        offset = 0,
                        octaveShift = 0
                    )
                )
            } else {
                unmappedPitches.add(original)
            }
        }

        val compatible = adjustments.size
        val incompatible = pitches.size - compatible
        val status = when {
            incompatible == 0 -> CompatibilityStatus.PERCUSSION_MATCH
            compatible > 0 -> CompatibilityStatus.PARTIAL_MATCH
            else -> CompatibilityStatus.INCOMPATIBLE
        }

        val mergedSlotWarnings = pitches.distinct()
            .mapNotNull { orig -> mapPercussionPitch(orig)?.let { it to orig } }
            .groupBy({ it.first }, { it.second })
            .values
            .count { it.size > 1 }

        val explanation = when (status) {
            CompatibilityStatus.PERCUSSION_MATCH -> buildString {
                append("GM percussion events map to distinct Composer note slots without melodic octave transposition")
                if (instrumentMatchReason.isNotBlank()) {
                    append(" ($instrumentMatchReason)")
                }
                append(".")
                if (mergedSlotWarnings > 0) {
                    append(" Note: $mergedSlotWarnings extended GM drum sub-group(s) share a Composer percussion slot.")
                }
            }
            CompatibilityStatus.PARTIAL_MATCH ->
                "$compatible of ${pitches.size} drum notes map to GM percussion (35..87). Unrepresentable MIDI drum note(s): ${unmappedPitches.sorted().joinToString(", ")}."
            else ->
                "None of the MIDI notes (${unmappedPitches.sorted().joinToString(", ")}) are standard GM percussion hits (35..87)."
        }

        return MonsterCompatibility(
            monster = monster,
            status = status,
            totalNotes = pitches.size,
            compatibleNotes = compatible,
            incompatibleNotes = incompatible,
            minimumInputPitch = minPitch,
            maximumInputPitch = maxPitch,
            octaveShift = 0,
            adjustments = adjustments,
            explanation = explanation,
            instrumentSuitability = instrumentSuitability,
            instrumentMatchReason = instrumentMatchReason
        )
    }

    private fun evaluatePercussionForTrack(
        monster: Monster,
        track: MidiTrackData,
        pitches: List<Int>
    ): MonsterCompatibility {
        val minPitch = pitches.minOrNull() ?: 0
        val maxPitch = pitches.maxOrNull() ?: 0

        if (monster.role != MonsterRole.PERCUSSION) {
            return MonsterCompatibility(
                monster = monster,
                status = CompatibilityStatus.INCOMPATIBLE,
                totalNotes = pitches.size,
                compatibleNotes = 0,
                incompatibleNotes = pitches.size,
                minimumInputPitch = minPitch,
                maximumInputPitch = maxPitch,
                octaveShift = 0,
                adjustments = emptyList(),
                explanation = if (monster.role == MonsterRole.PITCHED_PERCUSSION) {
                    "Tuned pitched-percussion monsters (${monster.name}) are evaluated on melodic tracks within their verified note range, not as unpitched drum kits."
                } else {
                    "Melodic monsters should not be assigned to unpitched percussion tracks."
                },
                instrumentSuitability = -100,
                instrumentMatchReason = "Non-drum monster on percussion track"
            )
        }

        val (suitability, reason) = scorePercussionSuitability(monster, track, pitches)
        return analyzePercussionPitches(monster, pitches, suitability, reason)
    }

    // --------------------------------------------------
    // INSTRUMENT SUITABILITY SCORING
    // --------------------------------------------------

    private fun containsWholeWord(haystackLower: String, targetName: String): Boolean {
        val needle = targetName.trim().lowercase()
        if (needle.isEmpty()) return false
        return Regex("\\b" + Regex.escape(needle) + "\\b").containsMatchIn(haystackLower)
    }

    private fun scorePercussionSuitability(
        monster: Monster,
        track: MidiTrackData,
        pitches: List<Int>
    ): Pair<Int, String> {
        val bankMsb = track.bankMsb
        val bankLsb = track.bankLsb
        if (track.program == monster.midiProgram && bankMsb == monster.midiBankSelectMsb && bankMsb >= 122) {
            val lsbSuffix = if (bankLsb != 0) " (LSB $bankLsb)" else ""
            return 120 to "Exact MSM percussion program/bank match$lsbSuffix"
        }

        val lowerName = track.name.lowercase()
        val hasKick = pitches.any { it in listOf(35, 36) }
        val hasSnare = pitches.any { it in listOf(38, 40) }
        val hasCymbalOrHat = pitches.any { it in listOf(42, 44, 46, 49, 51, 52, 55, 57, 59) }
        val hasHandDrum = pitches.any { it in 60..64 }
        val hasAux = pitches.any { it in listOf(54, 56, 69, 70, 75, 80, 81) }
        val isFullKit = (if (hasKick) 1 else 0) + (if (hasSnare) 1 else 0) + (if (hasCymbalOrHat) 1 else 0) >= 2

        val family = monster.instrumentFamily
        var score = 40
        val reasons = mutableListOf<String>()

        when {
            (track.program == 25 || lowerName.contains("electronic") || lowerName.contains("techno") || lowerName.contains("808") || lowerName.contains("909")) &&
                family == "percussion_electronic" -> {
                score += 50
                reasons.add("Electronic percussion match")
            }
            (!hasKick && !hasSnare && hasCymbalOrHat) &&
                family == "percussion_cymbal" -> {
                score += 50
                reasons.add("Cymbal/hi-hat percussion match")
            }
            (!hasKick && !hasSnare && !hasCymbalOrHat && hasHandDrum) &&
                family == "percussion_hand_drum" -> {
                score += 50
                reasons.add("Hand drum percussion match")
            }
            (hasKick && !hasSnare && !hasCymbalOrHat) &&
                family == "percussion_kick" -> {
                score += 50
                reasons.add("Kick drum match")
            }
            (hasSnare && !hasKick && !hasCymbalOrHat) &&
                family == "percussion_snare" -> {
                score += 50
                reasons.add("Snare drum match")
            }
            (!isFullKit && hasAux) &&
                family == "percussion_auxiliary" -> {
                score += 45
                reasons.add("Auxiliary percussion match")
            }
            isFullKit && family == "percussion_kit" -> {
                score += 55
                reasons.add("Full drum kit match")
            }
            family == "percussion_kit" -> {
                score += 35
                reasons.add("General drum kit")
            }
        }

        // Track name hints are strictly supplementary tie-breakers
        if (containsWholeWord(lowerName, monster.name)) {
            score += 12
            reasons.add("Supplementary track-name hint")
        }

        // Prefer common monsters slightly ahead of rare variants within the same tier
        if (!monster.name.startsWith("Rare ", ignoreCase = true)) {
            score += 3
        }

        return score to (reasons.firstOrNull() ?: "Percussion role match")
    }

    private fun scoreMelodicInstrumentSuitability(
        monster: Monster,
        track: MidiTrackData
    ): Pair<Int, String> {
        val bankMsb = track.bankMsb
        val bankLsb = track.bankLsb
        val lowerName = track.name.lowercase()
        val gmFamilyFromProgram = generalMidiFamily(track.program)
        val effectiveFamily = gmFamilyFromProgram ?: inferFamilyFromName(lowerName)
        val monsterFamily = monster.instrumentFamily

        // 1. Evaluate actual MIDI Bank MSB / Program / Family FIRST
        var baseScore = 10
        var primaryReason = "Pitch-compatible melodic instrument"

        if (bankMsb > 0 && track.program == monster.midiProgram && bankMsb == monster.midiBankSelectMsb) {
            baseScore = 120
            primaryReason = if (bankLsb != 0) {
                "Exact MSM program & Bank MSB $bankMsb match (LSB $bankLsb)"
            } else {
                "Exact MSM program & Bank MSB $bankMsb match"
            }
        } else if (track.program == 0 && bankMsb == 0) {
            // Standard GM Program 0 = Acoustic Grand Piano (0-based).
            // Tweedle sits at (program=0, msb=0) in Composer SoundFont, but piano monsters match GM Program 0 musically.
            if (monsterFamily == "piano") {
                val isCommon = !monster.name.startsWith("Rare ", ignoreCase = true)
                baseScore = if (bankLsb == 0) 96 else 90
                if (isCommon) baseScore += 3
                primaryReason = if (bankLsb == 0) {
                    "Piano family match (GM Program 0)"
                } else {
                    "Piano family match (GM Program 0, Bank LSB $bankLsb)"
                }
            } else if (monster.id == "200") {
                baseScore = 70
                primaryReason = "Composer SoundFont Program 0 entry (vocal timbre)"
            }
        } else if (track.program >= 0 && bankMsb == 0 && monster.midiBankSelectMsb == 0 && track.program == monster.midiProgram) {
            baseScore = if (bankLsb == 0) 100 else 92
            primaryReason = if (bankLsb == 0) {
                "Exact GM program ${track.program} match"
            } else {
                "GM program ${track.program} match (Bank LSB $bankLsb)"
            }
        } else if (gmFamilyFromProgram != null && monsterFamily == gmFamilyFromProgram) {
            val commonBonus = if (!monster.name.startsWith("Rare ", ignoreCase = true)) 4 else 0
            baseScore = 76 + commonBonus
            primaryReason = "GM instrument family match ($gmFamilyFromProgram, prog ${track.program})"
        } else if (track.program < 0 && effectiveFamily != null && monsterFamily == effectiveFamily) {
            // Track name infers instrument family ONLY when no MIDI Program Change exists
            val commonBonus = if (!monster.name.startsWith("Rare ", ignoreCase = true)) 4 else 0
            baseScore = 65 + commonBonus
            primaryReason = "Track name family match ($effectiveFamily; no GM program set)"
        } else if (effectiveFamily != null && isRelatedFamily(effectiveFamily, monsterFamily)) {
            baseScore = 45
            primaryReason = "Related instrument role ($monsterFamily)"
        } else if (track.program < 0 && monsterFamily == "vocal") {
            baseScore = 30
            primaryReason = "Melodic vocal fallback"
        }

        // 2. Track-name matching is STRICTLY supplementary (+12 max) and never overrides GM instrument identity
        val supplementaryBoost = if (containsWholeWord(lowerName, monster.name)) 12 else 0
        val finalScore = baseScore + supplementaryBoost
        val finalReason = if (supplementaryBoost > 0) {
            "$primaryReason + track-name match"
        } else {
            primaryReason
        }

        return finalScore to finalReason
    }

    private fun generalMidiFamily(program: Int): String? {
        return when (program) {
            in 0..7 -> "piano"
            in 8..15 -> "chromatic_percussion"
            in 16..23 -> "organ"
            in 24..31 -> "guitar"
            in 32..39 -> "bass"
            in 40..46 -> "strings"
            47 -> "chromatic_percussion" // Timpani
            in 48..51 -> "strings"
            in 52..54 -> "vocal"        // Choir Aahs, Voice Oohs, Synth Voice
            in 56..63 -> "brass"
            in 64..71 -> "reed"
            in 72..79 -> "woodwind"
            in 80..87 -> "synth_lead"
            in 88..95 -> "synth_pad"
            in 96..103 -> "synth_fx"
            in 104..107 -> "guitar"      // Sitar, Banjo, Shamisen, Koto (plucked)
            108 -> "chromatic_percussion" // Kalimba
            109 -> "reed"                // Bagpipe
            110 -> "strings"             // Fiddle
            111 -> "reed"                // Shanai
            in 112..114 -> "chromatic_percussion" // Tinkle Bell, Agogo, Steel Drums
            else -> null
        }
    }

    private fun inferFamilyFromName(lowerName: String): String? {
        return when {
            listOf("piano", "keys", "keyboard", "harpsi", "clav").any { lowerName.contains(it) } -> "piano"
            listOf("bass", "sub").any { lowerName.contains(it) } -> "bass"
            listOf("guitar", "gtr", "strum", "plucked").any { lowerName.contains(it) } -> "guitar"
            listOf("string", "violin", "viola", "cello", "orch").any { lowerName.contains(it) } -> "strings"
            listOf("choir", "voice", "vocal", "vox", "sing", "aah", "ooh").any { lowerName.contains(it) } -> "vocal"
            listOf("brass", "horn", "trumpet", "trombone", "tuba").any { lowerName.contains(it) } -> "brass"
            listOf("sax", "oboe", "clarinet", "bassoon", "reed").any { lowerName.contains(it) } -> "reed"
            listOf("flute", "piccolo", "recorder", "whistle", "pipe", "ocarina").any { lowerName.contains(it) } -> "woodwind"
            listOf("lead", "square", "saw", "synth").any { lowerName.contains(it) } -> "synth_lead"
            listOf("pad", "halo", "warm", "sweep", "atmo").any { lowerName.contains(it) } -> "synth_pad"
            listOf("bell", "glock", "marimba", "xylo", "vibra", "timpani", "steel").any { lowerName.contains(it) } -> "chromatic_percussion"
            else -> null
        }
    }

    private fun isRelatedFamily(target: String, candidate: String): Boolean {
        return when (target) {
            "piano" -> candidate in setOf("chromatic_percussion", "guitar", "organ")
            "organ" -> candidate in setOf("synth_pad", "brass", "woodwind")
            "guitar" -> candidate in setOf("bass", "piano")
            "bass" -> candidate in setOf("brass", "guitar")
            "strings" -> candidate in setOf("synth_pad", "vocal")
            "vocal" -> candidate in setOf("synth_pad", "strings", "reed")
            "brass" -> candidate in setOf("reed", "bass")
            "reed" -> candidate in setOf("woodwind", "brass", "vocal")
            "woodwind" -> candidate in setOf("reed", "synth_lead")
            "synth_lead" -> candidate in setOf("synth_fx", "synth_pad", "woodwind")
            "synth_pad" -> candidate in setOf("vocal", "strings", "synth_lead")
            "synth_fx" -> candidate in setOf("synth_lead", "synth_pad")
            "chromatic_percussion" -> candidate in setOf("piano")
            else -> false
        }
    }

    // --------------------------------------------------
    // OCTAVE EVALUATION
    // --------------------------------------------------

    private fun evaluateShift(
        monster: Monster,
        pitches: List<Int>,
        shift: Int
    ): MonsterCompatibility {
        val adjustments = mutableListOf<PitchAdjustment>()

        pitches.forEach { original ->
            val adjusted = original + shift

            if (adjusted !in 0..127) {
                return@forEach
            }

            val segment = findSegment(
                monster,
                adjusted
            ) ?: return@forEach

            val stored = adjusted - segment.offset

            if (stored !in validMsmPitches) {
                return@forEach
            }

            adjustments.add(
                PitchAdjustment(
                    originalPitch = original,
                    adjustedPitch = adjusted,
                    storedPitch = stored,
                    offset = segment.offset,
                    octaveShift = shift
                )
            )
        }

        val total = pitches.size
        val compatible = adjustments.size
        val incompatible = total - compatible

        val status = when {
            compatible == total && shift == 0 ->
                CompatibilityStatus.FULL_MATCH

            compatible == total ->
                CompatibilityStatus.OCTAVE_ADJUSTABLE

            compatible > 0 ->
                CompatibilityStatus.PARTIAL_MATCH

            else ->
                CompatibilityStatus.INCOMPATIBLE
        }

        val explanation = when (status) {
            CompatibilityStatus.FULL_MATCH ->
                "All notes fit without octave adjustment."

            CompatibilityStatus.OCTAVE_ADJUSTABLE ->
                "All notes fit after a ${shift}-semitone octave adjustment."

            CompatibilityStatus.PARTIAL_MATCH ->
                "$compatible of $total notes fit under a ${shift}-semitone shift. " +
                    "$incompatible notes fall outside this monster's playable range."

            CompatibilityStatus.INCOMPATIBLE ->
                "No notes fit this monster's available pitch segments."

            CompatibilityStatus.PERCUSSION_MATCH ->
                "Percussion monster matches rhythmic events."

            CompatibilityStatus.UNKNOWN ->
                "Verified pitch compatibility is unknown."
        }

        return MonsterCompatibility(
            monster = monster,
            status = status,
            totalNotes = total,
            compatibleNotes = compatible,
            incompatibleNotes = incompatible,
            minimumInputPitch = pitches.minOrNull() ?: 0,
            maximumInputPitch = pitches.maxOrNull() ?: 0,
            octaveShift = shift,
            adjustments = adjustments,
            explanation = explanation
        )
    }

    // --------------------------------------------------
    // MONSTER RECOMMENDATIONS
    // --------------------------------------------------

    fun rankAlternatives(
        pitches: List<Int>,
        excludeMonsterId: String? = null
    ): List<MonsterCompatibility> {
        return getAllMonsters()
            .filter { it.id != excludeMonsterId }
            .filter { it.role != MonsterRole.PERCUSSION && it.hasPitchData }
            .map {
                analyzeCompatibility(it, pitches)
            }
            .sortedWith(
                compareByDescending<MonsterCompatibility> {
                    it.accommodatesEntireTrack
                }.thenByDescending {
                    it.compatibleNotes
                }.thenBy {
                    abs(it.octaveShift)
                }.thenBy {
                    it.monster.name
                }
            )
    }

    private fun suitabilityTier(score: Int): Int = when {
        score >= 90 -> 4 // Exact program / bank / canonical drum kit match
        score >= 70 -> 3 // Direct GM family or drum role match
        score >= 40 -> 2 // Related instrument role
        score >= 0 -> 1  // Generic pitch-compatible fallback
        else -> 0        // Cross-role incompatible
    }

    fun rankForTrack(
        track: MidiTrackData,
        excludeMonsterId: String? = null,
        alreadyAssignedMonsterIds: Set<String> = emptySet(),
        includeUnverifiedAndIncompatible: Boolean = false
    ): List<MonsterCompatibility> {
        val percussionTrack = isPercussionTrack(track)

        val candidates = getAllMonsters()
            .filter { it.id != excludeMonsterId }
            .filter { monster ->
                if (includeUnverifiedAndIncompatible) {
                    true
                } else if (percussionTrack) {
                    monster.role == MonsterRole.PERCUSSION
                } else {
                    monster.role != MonsterRole.PERCUSSION && monster.hasPitchData
                }
            }
            .map { monster ->
                analyzeForTrack(monster, track)
            }
            .filter { compatibility ->
                includeUnverifiedAndIncompatible || compatibility.accommodatesEntireTrack
            }

        return candidates.sortedWith(
            compareByDescending<MonsterCompatibility> {
                it.accommodatesEntireTrack
            }.thenByDescending {
                it.compatibleNotes
            }.thenByDescending {
                suitabilityTier(it.instrumentSuitability)
            }.thenByDescending {
                // Diversity acts only as a gentle tie-breaker within the same suitability tier
                // so unsuitable monsters are never forced and repeated monsters remain possible.
                val diversityNudge = if (it.monster.id in alreadyAssignedMonsterIds) -6 else 0
                val octavePenalty = when {
                    abs(it.octaveShift) <= 12 -> 0
                    abs(it.octaveShift) == 24 -> -10
                    else -> -20
                }
                it.instrumentSuitability + diversityNudge + octavePenalty
            }.thenBy {
                abs(it.octaveShift)
            }.thenBy {
                it.monster.name
            }
        )
    }

    // --------------------------------------------------
    // SELECTED MONSTER
    // --------------------------------------------------

    fun analyzeSelectedMonster(
        monsterId: String,
        pitches: List<Int>
    ): MonsterCompatibility? {
        val monster = getMonster(monsterId)
            ?: return null

        return analyzeCompatibility(
            monster,
            pitches
        )
    }

    fun analyzeSelectedMonsterForTrack(
        monsterId: String,
        track: MidiTrackData
    ): MonsterCompatibility? {
        val monster = getMonster(monsterId)
            ?: return null

        return analyzeForTrack(monster, track)
    }

    // --------------------------------------------------
    // NEAREST PLAYABLE PITCH
    // --------------------------------------------------

    fun nearestPlayablePitch(
        monster: Monster,
        requestedPitch: Int
    ): PitchAdjustment? {
        if (!monster.hasPitchData) return null
        if (requestedPitch !in 0..127) return null

        val candidates = mutableListOf<PitchAdjustment>()

        monster.pitchSegments.forEach { segment ->
            val low = segment.minPitch
            val high = segment.maxPitch

            /*
             * Only consider pitches that actually map
             * to a supported MSM Composer note.
             */
            for (sounding in low..high) {
                val stored = sounding - segment.offset

                if (stored !in validMsmPitches) {
                    continue
                }

                candidates.add(
                    PitchAdjustment(
                        originalPitch = requestedPitch,
                        adjustedPitch = sounding,
                        storedPitch = stored,
                        offset = segment.offset,
                        octaveShift = sounding - requestedPitch
                    )
                )
            }
        }

        return candidates.minWithOrNull(
            compareBy<PitchAdjustment> {
                abs(it.adjustedPitch - requestedPitch)
            }.thenBy {
                it.adjustedPitch
            }
        )
    }

    // --------------------------------------------------
    // ASSIGNMENT VALIDATION
    // --------------------------------------------------

    fun canApproveAssignment(
        monsterId: String,
        pitches: List<Int>
    ): Boolean {
        val compatibility = analyzeSelectedMonster(
            monsterId,
            pitches
        ) ?: return false

        return compatibility.accommodatesEntireTrack
    }

    fun canApproveAssignmentForTrack(
        monsterId: String,
        track: MidiTrackData
    ): Boolean {
        val compatibility = analyzeSelectedMonsterForTrack(
            monsterId,
            track
        ) ?: return false

        return compatibility.accommodatesEntireTrack
    }

    // --------------------------------------------------
    // READABLE PART DESCRIPTIONS (ALL 67 MONSTERS)
    // --------------------------------------------------

    fun formatFamilyLabel(family: String): String {
        return when (family.trim().lowercase()) {
            "piano" -> "Piano / Keys"
            "chromatic_percussion" -> "Tuned Percussion"
            "organ" -> "Organ"
            "guitar" -> "Guitar / Plucked"
            "bass" -> "Bass"
            "strings" -> "Strings"
            "vocal" -> "Vocal / Choir"
            "brass" -> "Brass"
            "reed" -> "Reed / Woodwind"
            "woodwind" -> "Woodwind"
            "synth_lead" -> "Synth Lead"
            "synth_pad" -> "Synth Pad"
            "synth_fx" -> "Synth FX"
            "percussion_kit" -> "Drum Kit"
            "percussion_kick" -> "Kick Drum"
            "percussion_snare" -> "Snare Drum"
            "percussion_cymbal" -> "Cymbal / Hi-Hat"
            "percussion_hand_drum" -> "Hand Drum"
            "percussion_electronic" -> "Electronic Drums"
            "percussion_auxiliary" -> "Aux Percussion"
            "" -> "Instrument"
            else -> family.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
        }
    }

    fun formatMidiNoteName(midiPitch: Int): String {
        val names = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
        val note = names[((midiPitch % 12) + 12) % 12]
        val octave = (midiPitch / 12) - 1
        return "$note$octave"
    }

    fun describePlayableRange(monster: Monster): String {
        val familyLabel = formatFamilyLabel(monster.instrumentFamily)
        return when {
            monster.role == MonsterRole.PERCUSSION ->
                "Percussion • $familyLabel • GM Drums (MIDI 35–87)"
            monster.hasPitchData -> {
                val minP = monster.pitchSegments.minOf { it.minPitch }
                val maxP = monster.pitchSegments.maxOf { it.maxPitch }
                val roleLabel = if (monster.role == MonsterRole.PITCHED_PERCUSSION) "Tuned Perc" else "Melodic"
                "$roleLabel • $familyLabel • ${formatMidiNoteName(minP)}–${formatMidiNoteName(maxP)} (MIDI $minP–$maxP)"
            }
            else -> {
                val roleLabel = if (monster.role == MonsterRole.PITCHED_PERCUSSION) "Tuned Perc" else "Melodic"
                "$roleLabel • $familyLabel • Pitch range unverified (previewable)"
            }
        }
    }

    // --------------------------------------------------
    // DATABASE RESET
    // --------------------------------------------------

    fun clear() {
        synchronized(monsters) {
            monsters.clear()
        }
    }
}
