package com.cyndyrfyrestudios.msmcmt

import java.math.BigInteger

data class QuantizedNote(
    val msmNote: Int,
    val writtenPitch: Int,
    val time: Long,
    val length: Long
)

data class QuantizedTrackResult(
    val notes: List<QuantizedNote>,
    val dedupedUnisons: Int,
    val truncatedOverlaps: Int,
    val clampedShortNotes: Int
)

/**
 * Shared Phase 2A timing & quantization engine in Kotlin, matching msmconverter.py exactly.
 *
 * Key invariants:
 * - Never pre-rounds `ticksPerBeat / (minimumNote / 4.0)` to an integer (eliminates cumulative drift).
 * - Uses exact arbitrary-precision half-up integer arithmetic (`(2 * num + den) / (2 * den)`).
 * - Quantizes note start and end endpoints monotonically on the continuous timeline so adjacent
 *   notes sharing a boundary tick never open gaps or falsely overlap.
 * - Maps multi-tempo MIDI timelines via cumulative real-time microseconds onto MSM Composer's
 *   single scalar BPM grid.
 * - Resolves same-pitch collisions after quantization (merges unison retriggers snapped to the
 *   same step and truncates overlapping held tails cleanly while keeping polyphonic voices intact).
 */
object MidiQuantizer {

    private val CONSTANT_MICROS_SCALE = BigInteger.valueOf(240_000_000L)

    fun normalizeTempoEvents(
        tempoChanges: List<TempoEvent>,
        fallbackBpm: Int
    ): List<TempoEvent> {
        val defaultMicros = (60_000_000.0 / fallbackBpm.coerceIn(1, 1000))
            .let { kotlin.math.round(it).toInt().coerceAtLeast(1) }

        if (tempoChanges.isEmpty()) {
            return listOf(TempoEvent(0L, defaultMicros, fallbackBpm.coerceIn(1, 1000)))
        }

        val sorted = tempoChanges.sortedBy { it.tick }
        val collapsedTick = mutableListOf<TempoEvent>()
        for (ev in sorted) {
            if (collapsedTick.isNotEmpty() && collapsedTick.last().tick == ev.tick) {
                collapsedTick[collapsedTick.lastIndex] = ev
            } else {
                collapsedTick.add(ev)
            }
        }

        val withZero = mutableListOf<TempoEvent>()
        if (collapsedTick.first().tick > 0L) {
            withZero.add(TempoEvent(0L, 500_000, 120))
        }
        withZero.addAll(collapsedTick)

        val deduped = mutableListOf<TempoEvent>()
        for (ev in withZero) {
            if (deduped.isEmpty() ||
                deduped.last().microsecondsPerQuarterNote != ev.microsecondsPerQuarterNote
            ) {
                deduped.add(ev)
            }
        }
        return deduped
    }

    fun quantizeTick(
        tick: Long,
        ticksPerBeat: Int,
        minimumNote: Int,
        targetTempoBpm: Int,
        tempoChanges: List<TempoEvent> = emptyList(),
        hasTempoChanges: Boolean = tempoChanges.size > 1
    ): Long {
        require(tick >= 0L) { "Negative note position detected: $tick" }
        require(ticksPerBeat > 0) { "Invalid ticksPerBeat: $ticksPerBeat" }
        require(minimumNote in listOf(8, 16, 32)) { "Minimum note must be 8, 16, or 32." }
        require(targetTempoBpm in 1..1000) { "Invalid target tempo: $targetTempoBpm" }

        val normalizedTempos = if (hasTempoChanges && tempoChanges.size > 1) {
            normalizeTempoEvents(tempoChanges, targetTempoBpm)
        } else {
            emptyList()
        }

        val bigTick = BigInteger.valueOf(tick)
        val bigMinNote = BigInteger.valueOf(minimumNote.toLong())
        val bigPpq = BigInteger.valueOf(ticksPerBeat.toLong())

        if (!hasTempoChanges || normalizedTempos.size <= 1) {
            val num = bigTick.multiply(bigMinNote)
            val den = BigInteger.valueOf(4L).multiply(bigPpq)
            return roundHalfUpPositive(num, den).toLong()
        }

        var elapsedMicrosTimesPpq = BigInteger.ZERO
        for (i in normalizedTempos.indices) {
            val segStart = normalizedTempos[i].tick
            if (tick <= segStart) break

            val segEnd = if (i + 1 < normalizedTempos.size) {
                minOf(tick, normalizedTempos[i + 1].tick)
            } else {
                tick
            }

            val delta = segEnd - segStart
            if (delta > 0L) {
                val term = BigInteger.valueOf(delta)
                    .multiply(BigInteger.valueOf(normalizedTempos[i].microsecondsPerQuarterNote.toLong()))
                elapsedMicrosTimesPpq = elapsedMicrosTimesPpq.add(term)
            }
        }

        val num = elapsedMicrosTimesPpq
            .multiply(BigInteger.valueOf(targetTempoBpm.toLong()))
            .multiply(bigMinNote)
        val den = CONSTANT_MICROS_SCALE.multiply(bigPpq)
        return roundHalfUpPositive(num, den).toLong()
    }

    private fun roundHalfUpPositive(numerator: BigInteger, denominator: BigInteger): BigInteger {
        val two = BigInteger.valueOf(2L)
        return numerator.multiply(two).add(denominator).divide(denominator.multiply(two))
    }

    fun quantizeTrackNotes(
        notes: List<MidiNote>,
        msmNotes: List<Int>,
        writtenPitches: List<Int>,
        ticksPerBeat: Int,
        minimumNote: Int,
        targetTempoBpm: Int,
        tempoChanges: List<TempoEvent> = emptyList(),
        hasTempoChanges: Boolean = tempoChanges.size > 1
    ): QuantizedTrackResult {
        require(notes.size == msmNotes.size && notes.size == writtenPitches.size) {
            "Notes, msmNotes, and writtenPitches sizes must match."
        }

        if (notes.isEmpty()) {
            return QuantizedTrackResult(emptyList(), 0, 0, 0)
        }

        data class EndpointNote(
            val msmNote: Int,
            val writtenPitch: Int,
            val qStart: Long,
            var qEnd: Long
        )

        var clampedShortNotes = 0
        val byMsmCode = linkedMapOf<Int, MutableList<EndpointNote>>()

        for (i in notes.indices) {
            val raw = notes[i]
            require(raw.startTick >= 0L && raw.endTick > raw.startTick) {
                "Invalid note timing: [${raw.startTick}, ${raw.endTick})"
            }

            val qStart = quantizeTick(
                tick = raw.startTick,
                ticksPerBeat = ticksPerBeat,
                minimumNote = minimumNote,
                targetTempoBpm = targetTempoBpm,
                tempoChanges = tempoChanges,
                hasTempoChanges = hasTempoChanges
            )
            val rawQEnd = quantizeTick(
                tick = raw.endTick,
                ticksPerBeat = ticksPerBeat,
                minimumNote = minimumNote,
                targetTempoBpm = targetTempoBpm,
                tempoChanges = tempoChanges,
                hasTempoChanges = hasTempoChanges
            )
            val qEnd = if (rawQEnd <= qStart) {
                clampedShortNotes++
                qStart + 1L
            } else {
                rawQEnd
            }

            val entry = EndpointNote(
                msmNote = msmNotes[i],
                writtenPitch = writtenPitches[i],
                qStart = qStart,
                qEnd = qEnd
            )
            byMsmCode.getOrPut(entry.msmNote) { mutableListOf() }.add(entry)
        }

        var dedupedUnisons = 0
        var truncatedOverlaps = 0
        val resolvedAll = mutableListOf<QuantizedNote>()

        for ((_, group) in byMsmCode) {
            group.sortWith(compareBy<EndpointNote> { it.qStart }.thenBy { it.qEnd })
            val merged = mutableListOf<EndpointNote>()

            for (curr in group) {
                if (merged.isEmpty()) {
                    merged.add(curr)
                    continue
                }
                val prev = merged.last()
                if (curr.qStart == prev.qStart) {
                    dedupedUnisons++
                    if (curr.qEnd > prev.qEnd) {
                        prev.qEnd = curr.qEnd
                    }
                } else {
                    if (curr.qStart < prev.qEnd) {
                        truncatedOverlaps++
                        prev.qEnd = curr.qStart
                    }
                    merged.add(curr)
                }
            }

            for (item in merged) {
                resolvedAll.add(
                    QuantizedNote(
                        msmNote = item.msmNote,
                        writtenPitch = item.writtenPitch,
                        time = item.qStart,
                        length = item.qEnd - item.qStart
                    )
                )
            }
        }

        resolvedAll.sortWith(
            compareBy<QuantizedNote> { it.time }
                .thenBy { it.msmNote }
                .thenBy { it.length }
        )

        return QuantizedTrackResult(
            notes = resolvedAll,
            dedupedUnisons = dedupedUnisons,
            truncatedOverlaps = truncatedOverlaps,
            clampedShortNotes = clampedShortNotes
        )
    }

    fun formatTempoWarning(midi: ParsedMidi): String? {
        if (!midi.hasTempoChanges || midi.tempoChanges.size <= 1) return null
        val bpms = midi.tempoChanges.map { it.bpm }
        val minBpm = bpms.minOrNull() ?: midi.tempo
        val maxBpm = bpms.maxOrNull() ?: midi.tempo
        return "MIDI has ${midi.tempoChanges.size} tempo segments ($minBpm–$maxBpm BPM). " +
            "MSM Composer supports one song tempo, so note timings were real-time mapped " +
            "to dominant ${midi.tempo} BPM."
    }
}
