package com.cyndyrfyrestudios.msmcmt

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Monster selection & audition modal + assignment approval dialog,
 * styled with the Fantasy Monster Sanctum aesthetic.
 */
object MonsterPickerDialog {

    fun show(
        activity: ComponentActivity,
        trackIndex: Int,
        track: MidiTrackData,
        parsedMidi: ParsedMidi?,
        trackMapper: ManualTrackMapper,
        isHapticsEnabled: () -> Boolean,
        onDialogChanged: (AlertDialog?) -> Unit,
        onApproved: (MonsterCompatibility) -> Unit,
        onDismissed: () -> Unit,
        onNoMonsters: () -> Unit
    ) {
        val otherAssignedIds = trackMapper.getOtherAssignedMonsterIds(trackIndex)
        val ranked = MonsterMapping.rankForTrack(
            track = track,
            alreadyAssignedMonsterIds = otherAssignedIds,
            includeUnverifiedAndIncompatible = true
        )

        if (ranked.isEmpty()) {
            onNoMonsters()
            return
        }

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            setBackgroundColor(StudioTheme.bgBottom)
            setPadding(
                StudioTheme.dp(activity, 14),
                StudioTheme.dp(activity, 14),
                StudioTheme.dp(activity, 14),
                StudioTheme.dp(activity, 16)
            )
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(container)

        val currentAssignedId = trackMapper.getAssignedMonsterId(trackIndex)
        val currentAssignedName = currentAssignedId?.let { MonsterMapping.getMonster(it)?.name } ?: "Pending selection"

        val title = TextView(activity).apply {
            text = "✦ SUMMON MONSTER (${ranked.size})"
            textSize = 20f
            typeface = StudioTheme.headingFont(activity)
            setTextColor(StudioTheme.lanternGold)
            setShadowLayer(2f, 0f, 2f, StudioTheme.shadowColor)
        }

        val subtitle = TextView(activity).apply {
            text = "Part ${trackIndex + 1}: ${track.name} (${track.notes.size} notes)\n" +
                "Current pick: $currentAssignedName\n" +
                "Audition any monster performing this track before choosing."
            textSize = 14f
            typeface = StudioTheme.bodyFont(activity)
            setTextColor(StudioTheme.mossMuted)
            setLineSpacing(2f, 1.05f)
            setPadding(0, StudioTheme.dp(activity, 4), 0, StudioTheme.dp(activity, 8))
        }

        val previewStatusBar = TextView(activity).apply {
            text = "Preview idle — tap ▶ Audition on any monster to hear Part ${trackIndex + 1}"
            textSize = 13f
            typeface = StudioTheme.bodyFont(activity)
            setTextColor(StudioTheme.runeTeal)
            setPadding(
                StudioTheme.dp(activity, 12),
                StudioTheme.dp(activity, 10),
                StudioTheme.dp(activity, 12),
                StudioTheme.dp(activity, 10)
            )
            background = StudioTheme.carvedCardDrawable(
                activity,
                topColor = StudioTheme.stoneElevated,
                bottomColor = StudioTheme.stoneDeep,
                strokeColor = StudioTheme.runeStroke,
                radiusDp = 10
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(activity, 12) }
        }

        container.addView(title)
        container.addView(subtitle)
        container.addView(previewStatusBar)

        var dialogRef: AlertDialog? = null
        val auditionButtons = mutableMapOf<String, Button>()

        fun refreshPickerAuditionUi() {
            val activeInfo = MonsterAudioEngine.getCurrentAuditionInfo()
            if (activeInfo != null && activeInfo.first == trackIndex) {
                val activeName = MonsterMapping.getMonster(activeInfo.second)?.name ?: activeInfo.second
                previewStatusBar.text = "Now playing Part ${trackIndex + 1} with $activeName — tap another monster to switch"
                previewStatusBar.setTextColor(StudioTheme.lanternGold)
            } else {
                previewStatusBar.text = "Preview idle — tap ▶ Audition on any monster to hear Part ${trackIndex + 1}"
                previewStatusBar.setTextColor(StudioTheme.runeTeal)
            }
            auditionButtons.forEach { (id, btn) ->
                val active = MonsterAudioEngine.isAuditioning(trackIndex, id)
                btn.text = if (active) "⏹ Stop" else "▶ Audition"
                btn.background = StudioTheme.flatPillDrawable(
                    activity,
                    if (active) StudioTheme.crimsonRuby else StudioTheme.stoneElevated,
                    if (active) StudioTheme.lanternGold else StudioTheme.runeStroke,
                    8
                )
            }
        }

        ranked.forEach { candidate ->
            val m = candidate.monster
            val isCurrentlySelected = currentAssignedId == m.id
            val monsterCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    StudioTheme.dp(activity, 12),
                    StudioTheme.dp(activity, 12),
                    StudioTheme.dp(activity, 12),
                    StudioTheme.dp(activity, 12)
                )
                background = StudioTheme.carvedCardDrawable(
                    activity,
                    topColor = StudioTheme.stoneTop,
                    bottomColor = StudioTheme.stoneBottom,
                    strokeColor = if (isCurrentlySelected) StudioTheme.lanternGold else StudioTheme.runeStroke,
                    radiusDp = 14
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = StudioTheme.dp(activity, 10) }
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                StudioTheme.createPortraitCrest(
                    activity,
                    m,
                    sizeDp = 48,
                    isAuditioning = MonsterAudioEngine.isAuditioning(trackIndex, m.id)
                )
            )

            val infoCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(
                TextView(activity).apply {
                    text = if (isCurrentlySelected) "${m.name} (Active)" else m.name
                    textSize = 17f
                    typeface = StudioTheme.headingFont(activity)
                    setTextColor(StudioTheme.parchmentText)
                }
            )
            infoCol.addView(
                TextView(activity).apply {
                    text = StudioTheme.statusHeadline(candidate)
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(
                        if (candidate.accommodatesEntireTrack) StudioTheme.runeEmerald
                        else StudioTheme.lanternAmber
                    )
                }
            )
            infoCol.addView(
                TextView(activity).apply {
                    text = MonsterMapping.describePlayableRange(m)
                    textSize = 12.5f
                    typeface = StudioTheme.bodyFont(activity)
                    setTextColor(StudioTheme.runeTeal)
                }
            )
            infoCol.addView(
                TextView(activity).apply {
                    val reason = if (candidate.instrumentMatchReason.isNotBlank()) " • ${candidate.instrumentMatchReason}" else ""
                    text = "${candidate.compatibleNotes}/${candidate.totalNotes} notes • ${candidate.octaveShift} st$reason"
                    textSize = 13f
                    typeface = StudioTheme.bodyFont(activity)
                    setTextColor(StudioTheme.mossMuted)
                }
            )
            row.addView(infoCol)
            monsterCard.addView(row)

            val actionsRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = StudioTheme.dp(activity, 8) }
            }

            val isAuditioning = MonsterAudioEngine.isAuditioning(trackIndex, m.id)
            val auditionBtn = Button(activity).apply {
                text = if (isAuditioning) "⏹ Stop" else "▶ Audition"
                isAllCaps = false
                textSize = 14f
                typeface = StudioTheme.bodyFont(activity)
                setTextColor(StudioTheme.parchmentText)
                background = StudioTheme.flatPillDrawable(
                    activity,
                    if (isAuditioning) StudioTheme.crimsonRuby else StudioTheme.stoneElevated,
                    StudioTheme.runeStroke,
                    8
                )
                minHeight = StudioTheme.dp(activity, 48)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = StudioTheme.dp(activity, 8)
                }
                setOnClickListener { v ->
                    if (MonsterAudioEngine.isAuditioning(trackIndex, m.id)) {
                        MonsterAudioEngine.stop()
                        refreshPickerAuditionUi()
                    } else {
                        if (isHapticsEnabled()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        MonsterAudioEngine.playUiTap(activity)
                        parsedMidi?.let { midi ->
                            MonsterAudioEngine.auditionTrack(
                                context = activity,
                                trackIndex = trackIndex,
                                track = track,
                                monster = m,
                                ticksPerBeat = midi.ticksPerBeat,
                                tempoBpm = midi.tempo,
                                onFinished = {
                                    activity.runOnUiThread { refreshPickerAuditionUi() }
                                }
                            )
                            refreshPickerAuditionUi()
                        }
                    }
                }
            }
            auditionButtons[m.id] = auditionBtn
            actionsRow.addView(auditionBtn)

            val chooseBtn = Button(activity).apply {
                text = "Choose"
                isAllCaps = false
                textSize = 14f
                typeface = StudioTheme.headingFont(activity)
                setTextColor(StudioTheme.inkDark)
                background = StudioTheme.crystalButtonDrawable(activity, radiusDp = 8)
                minHeight = StudioTheme.dp(activity, 48)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { v ->
                    if (isHapticsEnabled()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.playUiConfirm(activity)
                    MonsterAudioEngine.stop()
                    dialogRef?.dismiss()
                    onApproved(candidate)
                }
            }
            actionsRow.addView(chooseBtn)

            monsterCard.addView(actionsRow)
            container.addView(monsterCard)
        }

        val dialog = AlertDialog.Builder(activity)
            .setView(scroll)
            .setNegativeButton("Cancel") { _, _ ->
                MonsterAudioEngine.stop()
            }
            .create()

        dialog.setOnDismissListener {
            onDialogChanged(null)
            MonsterAudioEngine.stop()
            onDismissed()
        }

        refreshPickerAuditionUi()
        dialogRef = dialog
        onDialogChanged(dialog)
        dialog.show()
    }

    fun requestApproval(
        activity: ComponentActivity,
        trackIndex: Int,
        result: MonsterCompatibility,
        parsedMidi: ParsedMidi?,
        trackMapper: ManualTrackMapper,
        initialAssignment: Boolean = false,
        isHapticsEnabled: () -> Boolean,
        onAssigned: () -> Unit
    ) {
        val monsterId = result.monster.id
        val currentId = trackMapper.getAssignedMonsterId(trackIndex)
        val currentName = currentId?.let { MonsterMapping.getMonster(it)?.name } ?: "Unassigned"

        val warning = when {
            result.accommodatesEntireTrack ->
                "All notes are accommodated cleanly."
            result.status == CompatibilityStatus.UNKNOWN ->
                "This monster lacks verified MSM Composer pitch bounds and cannot be exported reliably."
            result.compatibleNotes > 0 ->
                "${result.incompatibleNotes} notes fall outside a consistent playable octave shift."
            else ->
                "This monster is incompatible with this track (${result.explanation})."
        }

        val message = buildString {
            append("Current assignment: $currentName\n\n")
            append("Proposed monster: ${result.monster.name}\n")
            append("Instrument: ${MonsterMapping.describePlayableRange(result.monster)}\n")
            append("Compatibility: ${StudioTheme.statusHeadline(result)}\n")
            if (result.instrumentMatchReason.isNotBlank()) {
                append("Instrument fit: ${result.instrumentMatchReason}\n")
            }
            append("Notes accommodated: ${result.compatibleNotes}/${result.totalNotes}\n")
            append("Octave adjustment: ${result.octaveShift} semitones\n\n")
            append(warning)
            append("\n\nYour assignment will only change after approval.")
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(
                if (initialAssignment) "Approve initial monster?"
                else "Approve monster change?"
            )
            .setMessage(message)
            .setNeutralButton("▶ Audition") { _, _ -> }
            .setNegativeButton(
                if (initialAssignment) "Leave unassigned" else "Keep current"
            ) { _, _ ->
                MonsterAudioEngine.stop()
            }
            .setPositiveButton("Approve") { _, _ ->
                MonsterAudioEngine.stop()
                MonsterAudioEngine.playUiConfirm(activity)
                trackMapper.assign(parsedMidi, trackIndex, monsterId)
                Toast.makeText(activity, "${result.monster.name} assigned.", Toast.LENGTH_SHORT).show()
                onAssigned()
            }
            .create()

        dialog.setOnShowListener {
            val neutralBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            neutralBtn?.setTextColor(StudioTheme.runeEmerald)
            neutralBtn?.setOnClickListener { v ->
                if (MonsterAudioEngine.isAuditioning(trackIndex, result.monster.id)) {
                    MonsterAudioEngine.stop()
                    neutralBtn.text = "▶ Audition"
                } else {
                    if (isHapticsEnabled()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.playUiTap(activity)
                    parsedMidi?.let { midi ->
                        midi.tracks.getOrNull(trackIndex)?.let { track ->
                            neutralBtn.text = "⏹ Stop"
                            MonsterAudioEngine.auditionTrack(
                                context = activity,
                                trackIndex = trackIndex,
                                track = track,
                                monster = result.monster,
                                ticksPerBeat = midi.ticksPerBeat,
                                tempoBpm = midi.tempo,
                                onFinished = {
                                    activity.runOnUiThread { neutralBtn.text = "▶ Audition" }
                                }
                            )
                        }
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(StudioTheme.lanternGold)
        }

        dialog.setOnDismissListener {
            MonsterAudioEngine.stop()
        }

        dialog.show()
    }
}
