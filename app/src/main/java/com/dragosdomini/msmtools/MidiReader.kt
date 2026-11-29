
package com.cyndyrfyrestudios.msmcmt

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.util.ArrayDeque
import kotlin.math.roundToInt

data class MidiNote(
    val pitch: Int,
    val startTick: Long,
    val endTick: Long
)

data class MidiTrackData(
    val name: String,
    val program: Int,
    val bank: Int,
    val volume: Float,
    val posX: Int?,
    val posY: Int?,
    val flip: Int?,
    val muted: Int,
    val notes: List<MidiNote>,
    val channel: Int = 0,
    val isPercussion: Boolean = false
) {
    val bankMsb: Int
        get() = (bank shr 7) and 0x7F

    val bankLsb: Int
        get() = bank and 0x7F
}

data class TempoEvent(
    val tick: Long,
    val microsecondsPerQuarterNote: Int,
    val bpm: Int
)

data class ParsedMidi(
    val ticksPerBeat: Int,
    val tempo: Int,
    val timeNumerator: Int,
    val timeDenominator: Int,
    val songName: String,
    val tracks: List<MidiTrackData>,
    val tempoChanges: List<TempoEvent> = listOf(
        TempoEvent(
            tick = 0L,
            microsecondsPerQuarterNote = (60_000_000.0 / tempo.coerceAtLeast(1))
                .roundToInt()
                .coerceAtLeast(1),
            bpm = tempo
        )
    ),
    val initialTempo: Int = tempo,
    val hasTempoChanges: Boolean = false
)

object MidiReader {

    private data class RawEvent(
        val status: Int,
        val data: ByteArray,
        val tick: Long
    )

    private data class InstrumentKey(
        val channel: Int,
        val program: Int,
        val bank: Int
    )

    private data class OpenNote(
        val sourceTrackIndex: Int,
        val startTick: Long,
        val program: Int,
        val bank: Int
    )

    private data class ChannelState(
        // -1 means no Program Change event has been received.
        var program: Int = -1,

        var bankMsb: Int = 0,
        var bankLsb: Int = 0,

        var volume: Float = 1f,

        var posX: Int? = null,
        var posY: Int? = null,
        var flip: Int? = null,

        var muted: Int = 0,
        var sustainDown: Boolean = false
    ) {
        val bank: Int
            get() = (bankMsb shl 7) or bankLsb
    }

    private data class PartBuilder(
        val key: InstrumentKey,
        val notes: MutableList<MidiNote> = mutableListOf(),
        var volume: Float = 1f,
        var posX: Int? = null,
        var posY: Int? = null,
        var flip: Int? = null,
        var muted: Int = 0
    )

    private data class ChunkEvents(
        val trackIndex: Int,
        val name: String,
        val events: List<RawEvent>,
        val lastTick: Long
    )

    private data class IndexedTrackEvent(
        val trackIndex: Int,
        val eventIndex: Int,
        val event: RawEvent
    )

    private data class RawTempoEvent(
        val tick: Long,
        val order: Int,
        val microsecondsPerQuarterNote: Int
    )

    private data class RawTimeSigEvent(
        val tick: Long,
        val order: Int,
        val numerator: Int,
        val denominator: Int
    )

    private data class Metadata(
        val rawTempos: MutableList<RawTempoEvent> = mutableListOf(),
        val rawTimeSignatures: MutableList<RawTimeSigEvent> = mutableListOf(),
        var eventOrder: Int = 0,
        var songName: String = ""
    )

    // --------------------------------------------------
    // MAIN MIDI READER
    // --------------------------------------------------

    fun read(bytes: ByteArray): ParsedMidi {

        if (bytes.size < 14) {
            throw IOException("MIDI file is too small.")
        }

        val input = DataInputStream(
            ByteArrayInputStream(bytes)
        )

        if (readAscii(input, 4) != "MThd") {
            throw IOException("This is not a valid MIDI file.")
        }

        val headerLength = input.readInt()

        if (
            headerLength < 6 ||
            headerLength > input.available() + 6
        ) {
            throw IOException("Invalid MIDI header.")
        }

        val format = input.readUnsignedShort()
        val trackCount = input.readUnsignedShort()
        val division = input.readUnsignedShort()

        if (format !in 0..1) {
            throw IOException(
                "Only MIDI Format 0 and Format 1 are supported."
            )
        }

        if (format == 0 && trackCount != 1) {
            throw IOException(
                "MIDI Format 0 must contain exactly one track."
            )
        }

        if (trackCount <= 0) {
            throw IOException("The MIDI file contains no tracks.")
        }

        if ((division and 0x8000) != 0 || division == 0) {
            throw IOException(
                "Unsupported MIDI timing division."
            )
        }

        if (headerLength > 6) {
            input.skipBytes(headerLength - 6)
        }

        val metadata = Metadata()
        val rawChunks = mutableListOf<ChunkEvents>()
        var fallbackSongName = "Song"

        repeat(trackCount) { trackIndex ->

            if (input.available() < 8) {
                throw IOException(
                    "Unexpected end of MIDI file."
                )
            }

            val chunkName = readAscii(input, 4)

            if (chunkName != "MTrk") {
                throw IOException(
                    "Invalid MIDI track chunk at track ${trackIndex + 1}."
                )
            }

            val chunkLength = input.readInt()

            if (
                chunkLength < 0 ||
                chunkLength > input.available()
            ) {
                throw IOException(
                    "Invalid MIDI track length."
                )
            }

            val trackBytes = ByteArray(chunkLength)

            input.readFully(trackBytes)

            val trackEvents = readEvents(trackBytes)

            readMetadata(
                trackEvents,
                metadata
            )

            val trackName = extractTrackName(trackEvents, trackIndex)
            val trackLastTick = trackEvents.maxOfOrNull { it.tick } ?: 0L

            if (trackIndex == 0 && trackName.isNotBlank()) {
                fallbackSongName = trackName
            }

            rawChunks.add(
                ChunkEvents(
                    trackIndex = trackIndex,
                    name = trackName,
                    events = trackEvents,
                    lastTick = trackLastTick
                )
            )
        }

        val parsedTracks = parseAllTracks(rawChunks)

        if (parsedTracks.isEmpty()) {
            throw IOException(
                "No playable MIDI notes were found. " +
                    "Check that the MIDI file contains note events."
            )
        }

        val maxNoteEndTick = parsedTracks
            .flatMap { it.notes }
            .maxOfOrNull { it.endTick }
            ?: 0L

        val tempoSummary = resolveGlobalTempoMap(
            rawTempos = metadata.rawTempos,
            ticksPerBeat = division,
            maxNoteEndTick = maxNoteEndTick
        )

        val earliestTimeSig = metadata.rawTimeSignatures
            .sortedWith(compareBy<RawTimeSigEvent> { it.tick }.thenBy { it.order })
            .firstOrNull()

        return ParsedMidi(
            ticksPerBeat = division,
            tempo = tempoSummary.dominantBpm,
            timeNumerator = earliestTimeSig?.numerator ?: 4,
            timeDenominator = earliestTimeSig?.denominator ?: 4,
            songName = metadata.songName.ifBlank {
                fallbackSongName
            },
            tracks = parsedTracks,
            tempoChanges = tempoSummary.activeEvents,
            initialTempo = tempoSummary.initialBpm,
            hasTempoChanges = tempoSummary.hasTempoChanges
        )
    }

    // --------------------------------------------------
    // METADATA
    // --------------------------------------------------

    private fun readMetadata(
        events: List<RawEvent>,
        metadata: Metadata
    ) {

        for (event in events) {

            if (
                event.status != 0xFF ||
                event.data.isEmpty()
            ) {
                continue
            }

            when (event.data[0].toInt() and 0xFF) {

                0x03, 0x02 -> {

                    val name = String(
                        event.data.copyOfRange(
                            1,
                            event.data.size
                        ),
                        Charsets.UTF_8
                    ).trim()

                    if (
                        name.isNotBlank() &&
                        metadata.songName.isBlank()
                    ) {
                        metadata.songName = name
                    }
                }

                0x51 -> {

                    if (event.data.size >= 4) {

                        val micros =
                            ((event.data[1].toInt() and 0xFF) shl 16) or
                            ((event.data[2].toInt() and 0xFF) shl 8) or
                            (event.data[3].toInt() and 0xFF)

                        if (micros > 0) {
                            metadata.rawTempos.add(
                                RawTempoEvent(
                                    tick = event.tick,
                                    order = metadata.eventOrder++,
                                    microsecondsPerQuarterNote = micros
                                )
                            )
                        }
                    }
                }

                0x58 -> {

                    if (event.data.size >= 3) {

                        val numerator =
                            event.data[1].toInt() and 0xFF

                        val power =
                            event.data[2].toInt() and 0xFF

                        val denominator =
                            if (power in 0..7) {
                                1 shl power
                            } else {
                                0
                            }

                        if (
                            numerator in 1..12 &&
                            denominator in listOf(2, 4, 8)
                        ) {
                            metadata.rawTimeSignatures.add(
                                RawTimeSigEvent(
                                    tick = event.tick,
                                    order = metadata.eventOrder++,
                                    numerator = numerator,
                                    denominator = denominator
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private data class TempoSummary(
        val activeEvents: List<TempoEvent>,
        val initialBpm: Int,
        val dominantBpm: Int,
        val hasTempoChanges: Boolean
    )

    private fun microsToBpm(microsecondsPerQuarterNote: Int): Int {
        return (60_000_000.0 / microsecondsPerQuarterNote.coerceAtLeast(1))
            .roundToInt()
            .coerceIn(1, 1000)
    }

    private fun resolveGlobalTempoMap(
        rawTempos: List<RawTempoEvent>,
        ticksPerBeat: Int,
        maxNoteEndTick: Long
    ): TempoSummary {
        val defaultMicros = 500_000 // Standard MIDI default: 120 BPM

        if (rawTempos.isEmpty()) {
            val defaultEvent = TempoEvent(0L, defaultMicros, 120)
            return TempoSummary(
                activeEvents = listOf(defaultEvent),
                initialBpm = 120,
                dominantBpm = 120,
                hasTempoChanges = false
            )
        }

        // Sort chronologically across all tracks; if two events share a tick, latest order wins.
        val sorted = rawTempos.sortedWith(
            compareBy<RawTempoEvent> { it.tick }.thenBy { it.order }
        )

        val collapsedAtSameTick = mutableListOf<TempoEvent>()
        for (raw in sorted) {
            val event = TempoEvent(
                tick = raw.tick,
                microsecondsPerQuarterNote = raw.microsecondsPerQuarterNote,
                bpm = microsToBpm(raw.microsecondsPerQuarterNote)
            )
            if (collapsedAtSameTick.isNotEmpty() && collapsedAtSameTick.last().tick == event.tick) {
                collapsedAtSameTick[collapsedAtSameTick.lastIndex] = event
            } else {
                collapsedAtSameTick.add(event)
            }
        }

        val withInitial = mutableListOf<TempoEvent>()
        if (collapsedAtSameTick.first().tick > 0L) {
            withInitial.add(TempoEvent(0L, defaultMicros, 120))
        }
        withInitial.addAll(collapsedAtSameTick)

        // Ignore tempo events occurring at or after the final note end; they carry zero playback duration.
        val inSongRange = withInitial.filter {
            it.tick == 0L || (maxNoteEndTick > 0L && it.tick < maxNoteEndTick)
        }

        // Collapse consecutive redundant identical tempos so false duplicates don't trigger tempo warping.
        val activeEvents = mutableListOf<TempoEvent>()
        for (event in inSongRange) {
            if (activeEvents.isEmpty() ||
                activeEvents.last().microsecondsPerQuarterNote != event.microsecondsPerQuarterNote
            ) {
                activeEvents.add(event)
            }
        }

        val initialBpm = activeEvents.first().bpm
        val hasTempoChanges = activeEvents.size > 1

        if (!hasTempoChanges || maxNoteEndTick <= 0L) {
            return TempoSummary(
                activeEvents = activeEvents,
                initialBpm = initialBpm,
                dominantBpm = initialBpm,
                hasTempoChanges = false
            )
        }

        // Weight each BPM by its real-time playback duration across [0, maxNoteEndTick].
        val durationByBpm = linkedMapOf<Int, Double>()
        for (i in activeEvents.indices) {
            val segStart = activeEvents[i].tick
            val segEnd = if (i + 1 < activeEvents.size) {
                minOf(activeEvents[i + 1].tick, maxNoteEndTick)
            } else {
                maxNoteEndTick
            }
            val deltaTicks = (segEnd - segStart).coerceAtLeast(0L)
            if (deltaTicks > 0L) {
                val seconds = (deltaTicks.toDouble() / ticksPerBeat.toDouble()) *
                    (activeEvents[i].microsecondsPerQuarterNote.toDouble() / 1_000_000.0)
                val bpm = activeEvents[i].bpm
                durationByBpm[bpm] = (durationByBpm[bpm] ?: 0.0) + seconds
            }
        }

        val dominantBpm = durationByBpm.entries
            .maxWithOrNull { a, b ->
                val cmp = a.value.compareTo(b.value)
                if (cmp != 0) cmp else 0
            }?.key ?: initialBpm

        return TempoSummary(
            activeEvents = activeEvents,
            initialBpm = initialBpm,
            dominantBpm = dominantBpm,
            hasTempoChanges = true
        )
    }

    // --------------------------------------------------
    // UNIFIED CROSS-TRACK PARSING & SUSTAIN PEDAL
    // --------------------------------------------------

    private fun extractTrackName(
        events: List<RawEvent>,
        trackIndex: Int
    ): String {
        var trackName = "Track ${trackIndex + 1}"
        for (event in events) {
            if (
                event.status == 0xFF &&
                event.data.isNotEmpty() &&
                (event.data[0].toInt() and 0xFF) == 0x03
            ) {
                val name = String(
                    event.data.copyOfRange(1, event.data.size),
                    Charsets.UTF_8
                ).trim()
                if (name.isNotBlank()) {
                    trackName = name
                }
            }
        }
        return trackName
    }

    private fun parseAllTracks(
        chunks: List<ChunkEvents>
    ): List<MidiTrackData> {
        // Channel program/bank/layout state stays scoped per (trackIndex, channel) so two tracks
        // sharing a MIDI channel do not overwrite each other's instrument assignment.
        val trackChannelStates = Array(chunks.size) {
            mutableMapOf<Int, ChannelState>()
        }

        // CC64 sustain state is shared across all tracks belonging to the same MIDI file & channel.
        val sustainDownByChannel = mutableMapOf<Int, Boolean>()

        val partsByTrack = Array(chunks.size) {
            linkedMapOf<InstrumentKey, PartBuilder>()
        }

        val channelsSeenByTrack = Array(chunks.size) {
            mutableSetOf<Int>()
        }

        // Open and sustained notes are tracked per (channel, pitch) globally across the MIDI file,
        // while preserving each OpenNote's sourceTrackIndex, program, and bank.
        val openNotes = mutableMapOf<Pair<Int, Int>, ArrayDeque<OpenNote>>()
        val sustainedNotes = mutableMapOf<Pair<Int, Int>, OpenNote>()

        val timeline = mutableListOf<IndexedTrackEvent>()
        var songLastTick = 0L

        for (chunk in chunks) {
            songLastTick = maxOf(songLastTick, chunk.lastTick)
            chunk.events.forEachIndexed { eventIndex, event ->
                if (event.status != 0xFF) {
                    val channel = event.status and 0x0F
                    channelsSeenByTrack[chunk.trackIndex].add(channel)
                    timeline.add(
                        IndexedTrackEvent(
                            trackIndex = chunk.trackIndex,
                            eventIndex = eventIndex,
                            event = event
                        )
                    )
                }
            }
        }

        // Process globally in chronological order, preserving track and intra-track stream order at equal ticks.
        timeline.sortWith(
            compareBy<IndexedTrackEvent> { it.event.tick }
                .thenBy { it.trackIndex }
                .thenBy { it.eventIndex }
        )

        for (item in timeline) {
            val event = item.event
            val command = event.status and 0xF0
            val channel = event.status and 0x0F

            val state = trackChannelStates[item.trackIndex].getOrPut(channel) {
                ChannelState()
            }
            val sustainDown = sustainDownByChannel[channel] ?: false

            when (command) {
                // NOTE ON
                0x90 -> {
                    if (event.data.size < 2) continue

                    val pitch = event.data[0].toInt() and 0xFF
                    val velocity = event.data[1].toInt() and 0xFF
                    if (pitch !in 0..127) continue

                    val noteKey = channel to pitch

                    if (velocity == 0) {
                        releaseNote(
                            openNotes = openNotes,
                            sustainedNotes = sustainedNotes,
                            partsByTrack = partsByTrack,
                            channel = channel,
                            pitch = pitch,
                            tick = event.tick,
                            sustainDown = sustainDown
                        )
                    } else {
                        // Re-attacking a sustained pitch damps its previous sustained tail cleanly.
                        sustainedNotes.remove(noteKey)?.let { damped ->
                            recordCompletedNote(
                                partsByTrack = partsByTrack,
                                channel = channel,
                                pitch = pitch,
                                open = damped,
                                endTick = event.tick
                            )
                        }

                        val key = InstrumentKey(
                            channel = channel,
                            program = state.program,
                            bank = state.bank
                        )

                        partsByTrack[item.trackIndex].getOrPut(key) {
                            PartBuilder(
                                key = key,
                                volume = state.volume,
                                posX = state.posX,
                                posY = state.posY,
                                flip = state.flip,
                                muted = state.muted
                            )
                        }

                        openNotes.getOrPut(noteKey) {
                            ArrayDeque()
                        }.addLast(
                            OpenNote(
                                sourceTrackIndex = item.trackIndex,
                                startTick = event.tick,
                                program = state.program,
                                bank = state.bank
                            )
                        )
                    }
                }

                // NOTE OFF
                0x80 -> {
                    if (event.data.isNotEmpty()) {
                        val pitch = event.data[0].toInt() and 0xFF
                        releaseNote(
                            openNotes = openNotes,
                            sustainedNotes = sustainedNotes,
                            partsByTrack = partsByTrack,
                            channel = channel,
                            pitch = pitch,
                            tick = event.tick,
                            sustainDown = sustainDown
                        )
                    }
                }

                // CONTROL CHANGE
                0xB0 -> {
                    if (event.data.size < 2) continue

                    val controller = event.data[0].toInt() and 0xFF
                    val value = event.data[1].toInt() and 0xFF

                    when (controller) {
                        0 -> state.bankMsb = value
                        32 -> state.bankLsb = value
                        7 -> state.volume = value / 127f
                        64 -> {
                            val nowDown = value >= 64
                            if (sustainDown && !nowDown) {
                                releaseSustainedNotesForChannel(
                                    sustainedNotes = sustainedNotes,
                                    partsByTrack = partsByTrack,
                                    channel = channel,
                                    endTick = event.tick
                                )
                            }
                            sustainDownByChannel[channel] = nowDown
                        }
                        102 -> state.posX = value
                        103 -> state.posY = value
                        104 -> state.flip = if (value == 0) 0 else 1
                        105 -> state.muted = if (value == 0) 0 else 1
                    }
                }

                // PROGRAM CHANGE
                0xC0 -> {
                    if (event.data.isNotEmpty()) {
                        state.program = (event.data[0].toInt() and 0xFF).coerceIn(0, 127)
                    }
                }
            }
        }

        // CLOSE UNFINISHED HELD & SUSTAINED NOTES AT END OF SONG
        for ((noteKey, starts) in openNotes) {
            val channel = noteKey.first
            val pitch = noteKey.second
            while (starts.isNotEmpty()) {
                val open = starts.removeFirst()
                recordCompletedNote(
                    partsByTrack = partsByTrack,
                    channel = channel,
                    pitch = pitch,
                    open = open,
                    endTick = songLastTick
                )
            }
        }

        for ((noteKey, open) in sustainedNotes) {
            recordCompletedNote(
                partsByTrack = partsByTrack,
                channel = noteKey.first,
                pitch = noteKey.second,
                open = open,
                endTick = songLastTick
            )
        }
        sustainedNotes.clear()

        // BUILD OUTPUT PARTS IN ORIGINAL TRACK ORDER
        val outputParts = mutableListOf<MidiTrackData>()

        chunks.forEachIndexed { trackIdx, chunk ->
            val trackParts = partsByTrack[trackIdx]
            val seenChannels = channelsSeenByTrack[trackIdx]

            for ((key, part) in trackParts) {
                if (part.notes.isEmpty()) continue

                val channelName =
                    if (
                        trackParts.count { it.key.channel == key.channel } > 1 ||
                        seenChannels.size > 1
                    ) {
                        "Channel ${key.channel + 1}"
                    } else {
                        ""
                    }

                val instrumentName = getInstrumentName(key.program)

                val finalName = listOf(
                    chunk.name,
                    channelName,
                    instrumentName
                )
                    .filter { it.isNotBlank() }
                    .joinToString(" - ")

                val bankMsb = (key.bank shr 7) and 0x7F
                val isPercussionChannel =
                    key.channel == 9 || bankMsb == 120 || bankMsb == 128

                outputParts.add(
                    MidiTrackData(
                        name = finalName,
                        program = key.program,
                        bank = key.bank,
                        volume = part.volume,
                        posX = part.posX,
                        posY = part.posY,
                        flip = part.flip,
                        muted = part.muted,
                        notes = part.notes.sortedWith(
                            compareBy<MidiNote> { it.startTick }.thenBy { it.pitch }
                        ),
                        channel = key.channel,
                        isPercussion = isPercussionChannel
                    )
                )
            }
        }

        return outputParts
    }

    // --------------------------------------------------
    // NOTE CLOSING & SUSTAIN PEDAL
    // --------------------------------------------------

    private fun releaseNote(
        openNotes: MutableMap<
            Pair<Int, Int>,
            ArrayDeque<OpenNote>
        >,
        sustainedNotes: MutableMap<Pair<Int, Int>, OpenNote>,
        partsByTrack: Array<LinkedHashMap<InstrumentKey, PartBuilder>>,
        channel: Int,
        pitch: Int,
        tick: Long,
        sustainDown: Boolean
    ) {
        val noteKey = channel to pitch
        val starts = openNotes[noteKey] ?: return
        if (starts.isEmpty()) return

        val open = starts.removeFirst()
        if (starts.isEmpty()) {
            openNotes.remove(noteKey)
        }

        if (sustainDown) {
            sustainedNotes.remove(noteKey)?.let { previousSustained ->
                recordCompletedNote(
                    partsByTrack = partsByTrack,
                    channel = channel,
                    pitch = pitch,
                    open = previousSustained,
                    endTick = tick
                )
            }
            sustainedNotes[noteKey] = open
        } else {
            recordCompletedNote(
                partsByTrack = partsByTrack,
                channel = channel,
                pitch = pitch,
                open = open,
                endTick = tick
            )
        }
    }

    private fun releaseSustainedNotesForChannel(
        sustainedNotes: MutableMap<Pair<Int, Int>, OpenNote>,
        partsByTrack: Array<LinkedHashMap<InstrumentKey, PartBuilder>>,
        channel: Int,
        endTick: Long
    ) {
        val keysToRelease = sustainedNotes.keys.filter { it.first == channel }
        for (noteKey in keysToRelease) {
            val open = sustainedNotes.remove(noteKey) ?: continue
            recordCompletedNote(
                partsByTrack = partsByTrack,
                channel = noteKey.first,
                pitch = noteKey.second,
                open = open,
                endTick = endTick
            )
        }
    }

    private fun recordCompletedNote(
        partsByTrack: Array<LinkedHashMap<InstrumentKey, PartBuilder>>,
        channel: Int,
        pitch: Int,
        open: OpenNote,
        endTick: Long
    ) {
        val key = InstrumentKey(
            channel,
            open.program,
            open.bank
        )

        val part = partsByTrack[open.sourceTrackIndex].getOrPut(key) {
            PartBuilder(key)
        }

        if (endTick > open.startTick) {
            part.notes.add(
                MidiNote(
                    pitch = pitch,
                    startTick = open.startTick,
                    endTick = endTick
                )
            )
        }
    }

    // --------------------------------------------------
    // GENERAL MIDI INSTRUMENT NAMES
    // --------------------------------------------------

    private fun getInstrumentName(program: Int): String {

        val names = arrayOf(
            "Acoustic Grand Piano",
            "Bright Piano",
            "Electric Grand Piano",
            "Honky-tonk Piano",
            "Electric Piano 1",
            "Electric Piano 2",
            "Harpsichord",
            "Clavinet",
            "Celesta",
            "Glockenspiel",
            "Music Box",
            "Vibraphone",
            "Marimba",
            "Xylophone",
            "Tubular Bells",
            "Dulcimer",
            "Drawbar Organ",
            "Percussive Organ",
            "Rock Organ",
            "Church Organ",
            "Reed Organ",
            "Accordion",
            "Harmonica",
            "Tango Accordion",
            "Acoustic Guitar Nylon",
            "Acoustic Guitar Steel",
            "Electric Guitar Jazz",
            "Electric Guitar Clean",
            "Electric Guitar Muted",
            "Overdriven Guitar",
            "Distortion Guitar",
            "Guitar Harmonics",
            "Acoustic Bass",
            "Electric Bass Finger",
            "Electric Bass Pick",
            "Fretless Bass",
            "Slap Bass 1",
            "Slap Bass 2",
            "Synth Bass 1",
            "Synth Bass 2",
            "Violin",
            "Viola",
            "Cello",
            "Contrabass",
            "Tremolo Strings",
            "Pizzicato Strings",
            "Orchestral Harp",
            "Timpani",
            "String Ensemble 1",
            "String Ensemble 2",
            "Synth Strings 1",
            "Synth Strings 2",
            "Choir Aahs",
            "Voice Oohs",
            "Synth Voice",
            "Orchestra Hit",
            "Trumpet",
            "Trombone",
            "Tuba",
            "Muted Trumpet",
            "French Horn",
            "Brass Section",
            "Synth Brass 1",
            "Synth Brass 2",
            "Soprano Sax",
            "Alto Sax",
            "Tenor Sax",
            "Baritone Sax",
            "Oboe",
            "English Horn",
            "Bassoon",
            "Clarinet",
            "Piccolo",
            "Flute",
            "Recorder",
            "Pan Flute",
            "Blown Bottle",
            "Shakuhachi",
            "Whistle",
            "Ocarina",
            "Lead 1 Square",
            "Lead 2 Sawtooth",
            "Lead 3 Calliope",
            "Lead 4 Chiff",
            "Lead 5 Charang",
            "Lead 6 Voice",
            "Lead 7 Fifths",
            "Lead 8 Bass Lead",
            "Pad 1 New Age",
            "Pad 2 Warm",
            "Pad 3 Polysynth",
            "Pad 4 Choir",
            "Pad 5 Bowed",
            "Pad 6 Metallic",
            "Pad 7 Halo",
            "Pad 8 Sweep",
            "FX 1 Rain",
            "FX 2 Soundtrack",
            "FX 3 Crystal",
            "FX 4 Atmosphere",
            "FX 5 Brightness",
            "FX 6 Goblins",
            "FX 7 Echoes",
            "FX 8 Sci-fi",
            "Sitar",
            "Banjo",
            "Shamisen",
            "Koto",
            "Kalimba",
            "Bag Pipe",
            "Fiddle",
            "Shanai",
            "Tinkle Bell",
            "Agogo",
            "Steel Drums",
            "Woodblock",
            "Taiko Drum",
            "Melodic Tom",
            "Synth Drum",
            "Reverse Cymbal",
            "Guitar Fret Noise",
            "Breath Noise",
            "Seashore",
            "Bird Tweet",
            "Telephone Ring",
            "Helicopter",
            "Applause",
            "Gunshot"
        )

        return names.getOrElse(program) {
            if (program == -1) {
                "Instrument not specified"
            } else {
                "Program $program"
            }
        }
    }

    // --------------------------------------------------
    // MIDI EVENT READER
    // --------------------------------------------------

    private fun readEvents(
        bytes: ByteArray
    ): List<RawEvent> {

        val input = DataInputStream(
            ByteArrayInputStream(bytes)
        )

        val events = mutableListOf<RawEvent>()

        var tick = 0L
        var runningStatus = 0

        while (input.available() > 0) {

            val delta = readVariableLength(input)

            if (Long.MAX_VALUE - tick < delta) {
                throw IOException("MIDI tick overflow.")
            }

            tick += delta

            if (input.available() <= 0) {
                throw IOException(
                    "Unexpected end of MIDI event."
                )
            }

            val first = input.readUnsignedByte()

            val status: Int
            val firstData: Int?

            if (first < 0x80) {

                if (runningStatus == 0) {
                    throw IOException(
                        "Invalid MIDI running status."
                    )
                }

                status = runningStatus
                firstData = first

            } else {

                status = first
                firstData = null
            }

            // META EVENTS

            if (status == 0xFF) {

                runningStatus = 0

                if (input.available() < 1) {
                    throw IOException(
                        "Invalid MIDI meta event."
                    )
                }

                val type = input.readUnsignedByte()

                val length = readVariableLength(input)

                if (length > input.available()) {
                    throw IOException(
                        "Invalid MIDI meta event length."
                    )
                }

                val data = ByteArray(length.toInt())

                input.readFully(data)

                events.add(
                    RawEvent(
                        status = 0xFF,
                        data = byteArrayOf(type.toByte()) + data,
                        tick = tick
                    )
                )

                if (type == 0x2F) break

                continue
            }

            // SYSEX EVENTS

            if (status == 0xF0 || status == 0xF7) {

                runningStatus = 0

                val length = readVariableLength(input)

                if (length > input.available()) {
                    throw IOException(
                        "Invalid MIDI system event."
                    )
                }

                input.skipBytes(length.toInt())

                continue
            }

            if (status >= 0xF0) {

                runningStatus = 0

                throw IOException(
                    "Unsupported MIDI system event."
                )
            }

            // CHANNEL EVENTS

            runningStatus = status

            val command = status and 0xF0

            val dataLength = when (command) {

                0xC0, 0xD0 -> 1

                0x80, 0x90, 0xA0,
                0xB0, 0xE0 -> 2

                else -> throw IOException(
                    "Unknown MIDI channel event."
                )
            }

            val data = ByteArray(dataLength)

            if (firstData != null) {

                data[0] = firstData.toByte()

                for (i in 1 until dataLength) {

                    if (input.available() <= 0) {
                        throw IOException(
                            "Unexpected end of MIDI event."
                        )
                    }

                    data[i] = input.readByte()
                }

            } else {

                if (input.available() < dataLength) {
                    throw IOException(
                        "Incomplete MIDI channel event."
                    )
                }

                input.readFully(data)
            }

            events.add(
                RawEvent(
                    status = status,
                    data = data,
                    tick = tick
                )
            )
        }

        return events
    }

    // --------------------------------------------------
    // VARIABLE LENGTH VALUES
    // --------------------------------------------------

    private fun readVariableLength(
        input: DataInputStream
    ): Long {

        var value = 0L
        var count = 0

        while (true) {

            if (input.available() <= 0) {
                throw IOException(
                    "Unexpected end of MIDI variable-length value."
                )
            }

            val byte = input.readUnsignedByte()

            value = (value shl 7) or
                (byte and 0x7F).toLong()

            count++

            if (byte and 0x80 == 0) break

            if (count >= 4) {
                throw IOException(
                    "Invalid MIDI variable-length value."
                )
            }
        }

        return value
    }

    // --------------------------------------------------
    // ASCII READER
    // --------------------------------------------------

    private fun readAscii(
        input: DataInputStream,
        length: Int
    ): String {

        val bytes = ByteArray(length)

        input.readFully(bytes)

        return String(
            bytes,
            Charsets.US_ASCII
        )
    }
}
