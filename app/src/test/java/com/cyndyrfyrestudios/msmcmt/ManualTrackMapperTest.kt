package com.cyndyrfyrestudios.msmcmt

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

class ManualTrackMapperTest {

    private fun resolveAssetFile(relativeFromModule: String, relativeFromRoot: String): File {
        val fromModule = File(relativeFromModule)
        if (fromModule.isFile) return fromModule
        val fromRoot = File(relativeFromRoot)
        if (fromRoot.isFile) return fromRoot
        throw IllegalStateException("Unable to locate $relativeFromModule or $relativeFromRoot")
    }

    private fun sampleMelodicTrack(
        name: String = "Piano Lead",
        pitches: List<Int> = listOf(60, 64, 67, 72),
        program: Int = 0,
        bank: Int = 0,
        channel: Int = 0
    ): MidiTrackData {
        val notes = pitches.mapIndexed { idx, pitch ->
            MidiNote(
                pitch = pitch,
                startTick = idx * 480L,
                endTick = (idx + 1) * 480L
            )
        }
        return MidiTrackData(
            name = name,
            program = program,
            bank = bank,
            volume = 0.85f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = notes,
            channel = channel,
            isPercussion = false
        )
    }

    private fun sampleDrumTrack(
        name: String = "Drum Kit",
        pitches: List<Int> = listOf(36, 38, 42, 46)
    ): MidiTrackData {
        val notes = pitches.mapIndexed { idx, pitch ->
            MidiNote(
                pitch = pitch,
                startTick = idx * 240L,
                endTick = (idx + 1) * 240L
            )
        }
        return MidiTrackData(
            name = name,
            program = 0,
            bank = 128 shl 7,
            volume = 1.0f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = notes,
            channel = 9,
            isPercussion = true
        )
    }

    private fun sampleMidi(tracks: List<MidiTrackData>): ParsedMidi =
        ParsedMidi(
            ticksPerBeat = 480,
            tempo = 120,
            timeNumerator = 4,
            timeDenominator = 4,
            songName = "Manual Mapping Test",
            tracks = tracks
        )

    @Before
    fun setUp() {
        MonsterMapping.clear()
        val json = resolveAssetFile("src/main/assets/mdata.json", "app/src/main/assets/mdata.json").readText()
        MonsterMapping.loadFromJson(json)
    }

    @Test
    fun all67MonstersHaveReadablePartsAndCanBeAssignedManually() {
        val allMonsters = MonsterMapping.getAllMonsters()
        assertEquals(67, allMonsters.size)

        val midi = sampleMidi(listOf(sampleMelodicTrack()))
        val mapper = ManualTrackMapper()

        allMonsters.forEach { monster ->
            val summary = MonsterMapping.describePlayableRange(monster)
            assertTrue("${monster.name} should have a readable part summary", summary.isNotBlank())
            assertTrue(
                "${monster.name} readable summary should include role or range detail: $summary",
                summary.contains("Percussion") || summary.contains("Melodic") || summary.contains("Tuned Perc")
            )

            // Every monster can be inspected and manually selected onto a track without crashing
            val compatibility = mapper.assign(midi, 0, monster.id)
            assertEquals(monster.id, compatibility.monster.id)
            assertEquals(monster.id, mapper.getAssignedMonsterId(0))
            assertTrue(mapper.hasAssignment(0))
        }
    }

    @Test
    fun manualAssignRejectsInvalidTrackOrUnknownMonster() {
        val emptyTrack = sampleMelodicTrack(name = "Empty", pitches = emptyList())
        val validTrack = sampleMelodicTrack(name = "Lead")
        val midi = sampleMidi(listOf(emptyTrack, validTrack))
        val mapper = ManualTrackMapper()

        assertThrows(IllegalArgumentException::class.java) {
            mapper.assign(null, 0, "10")
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.assign(midi, 99, "10")
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.assign(midi, 0, "10") // empty track
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.assign(midi, 1, "not_a_real_monster")
        }
        assertFalse(mapper.hasAssignment(1))
    }

    @Test
    fun validateAllPassesForCompatibleMelodicAndPercussionManualAssignments() {
        val furcorn = MonsterMapping.getMonsterByName("Furcorn")
        val noggin = MonsterMapping.getMonsterByName("Noggin")
        assertNotNull(furcorn)
        assertNotNull(noggin)

        val emptyMetadataTrack = sampleMelodicTrack(name = "Tempo/Meta", pitches = emptyList())
        val vocalTrack = sampleMelodicTrack(name = "Vocal", pitches = listOf(60, 62, 64, 65), program = 52)
        val drumTrack = sampleDrumTrack(name = "Kit")
        val midi = sampleMidi(listOf(emptyMetadataTrack, vocalTrack, drumTrack))

        val mapper = ManualTrackMapper()
        mapper.assign(midi, 1, furcorn!!.id)
        mapper.assign(midi, 2, noggin!!.id)

        val report = mapper.validateAll(midi)
        assertTrue("Expected full validation pass: ${report.incompatible} / ${report.missing}", report.allPartsPassed)
        assertTrue(mapper.isValidated)
        assertEquals(2, report.passed.size)
        assertTrue(report.missing.isEmpty())
        assertTrue(report.incompatible.isEmpty())
        assertEquals(furcorn.id.toInt(), report.resolvedMonsterIds[1])
        assertEquals(noggin.id.toInt(), report.resolvedMonsterIds[2])

        // Reassigning or unassigning resets validation status
        mapper.unassign(2)
        assertFalse(mapper.isValidated)
        assertNull(mapper.getAssignedMonsterId(2))

        val incompleteReport = mapper.validateAll(midi)
        assertFalse(incompleteReport.allPartsPassed)
        assertEquals(listOf("Kit"), incompleteReport.missing)
    }

    @Test
    fun validateAllRejectsUnverifiedAndCrossRoleAssignments() {
        val whisp = MonsterMapping.getMonsterByName("Whisp")
        val noggin = MonsterMapping.getMonsterByName("Noggin")
        assertNotNull(whisp)
        assertNotNull(noggin)

        val melodicTrack = sampleMelodicTrack(name = "Synth", pitches = listOf(60, 64, 67))
        val midi = sampleMidi(listOf(melodicTrack))
        val mapper = ManualTrackMapper()

        // Unverified monster (Whisp) can be previewed/assigned manually but fails final validation
        mapper.assign(midi, 0, whisp!!.id)
        val unverifiedReport = mapper.validateAll(midi)
        assertFalse(unverifiedReport.allPartsPassed)
        assertEquals(1, unverifiedReport.incompatible.size)

        // Percussion monster (Noggin) on a melodic track fails role validation
        mapper.assign(midi, 0, noggin!!.id)
        val crossRoleReport = mapper.validateAll(midi)
        assertFalse(crossRoleReport.allPartsPassed)
        assertEquals(1, crossRoleReport.incompatible.size)
    }

    @Test
    fun mixerOverridesAndConverterPayloadPreserveManualMonsterIdsForPythonBridge() {
        val furcorn = MonsterMapping.getMonsterByName("Furcorn")!!
        val noggin = MonsterMapping.getMonsterByName("Noggin")!!

        val leadTrack = sampleMelodicTrack(name = "Lead", pitches = listOf(60, 64, 67), program = 80, bank = (2 shl 7) or 1)
        val drumTrack = sampleDrumTrack(name = "Drums")
        val originalMidi = sampleMidi(listOf(leadTrack, drumTrack))

        val mapper = ManualTrackMapper()
        mapper.assign(originalMidi, 0, furcorn.id)
        mapper.assign(originalMidi, 1, noggin.id)

        val effectiveMidi = mapper.applyMixerOverrides(
            midi = originalMidi,
            trackVolumeProvider = { idx -> if (idx == 0) 0.5f else 1.0f },
            trackMutedProvider = { idx -> idx == 1 }
        )

        // Original ParsedMidi must remain unmodified
        assertEquals(0.85f, originalMidi.tracks[0].volume, 0.0001f)
        assertEquals(0, originalMidi.tracks[1].muted)

        // Effective copy reflects mixer state
        assertEquals(0.425f, effectiveMidi.tracks[0].volume, 0.0001f)
        assertEquals(1, effectiveMidi.tracks[1].muted)

        val assignmentMap = mapper.toConverterAssignmentMap()
        MsmConverter.validateInput(effectiveMidi, 16, assignmentMap)

        val payloadJson = JSONObject(MsmConverter.buildMidiPayload(effectiveMidi, assignmentMap))
        val tracksJson = payloadJson.getJSONArray("tracks")
        assertEquals(2, tracksJson.length())

        val track0 = tracksJson.getJSONObject(0)
        assertEquals(furcorn.id.toInt(), track0.getInt("monster_id"))
        assertEquals(80, track0.getInt("program"))
        assertEquals(2, track0.getInt("bank_msb"))
        assertEquals(1, track0.getInt("bank_lsb"))
        assertEquals(0.425, track0.getDouble("volume"), 0.001)
        assertEquals(0, track0.getInt("muted"))
        assertEquals(3, track0.getJSONArray("notes").length())

        val track1 = tracksJson.getJSONObject(1)
        assertEquals(noggin.id.toInt(), track1.getInt("monster_id"))
        assertTrue(track1.getBoolean("is_percussion"))
        assertEquals(1, track1.getInt("muted"))

        // Invalid out-of-range assignment index throws IOException in converter validation
        assertThrows(IOException::class.java) {
            MsmConverter.validateInput(effectiveMidi, 16, mapOf(99 to furcorn.id.toInt()))
        }
    }
}
