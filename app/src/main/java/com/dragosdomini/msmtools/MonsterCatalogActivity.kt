package com.cyndyrfyrestudios.msmcmt

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Fantasy Monster Catalog View (Bestiary) that lists all 67 available monsters,
 * allows filtering by family/role, and lets users preview their associated portrait
 * and vocal/instrument audio samples with smooth pulse animations.
 */
object MonsterCatalogActivity {

    fun show(
        activity: ComponentActivity,
        isHapticsEnabled: () -> Boolean
    ) {
        val ctx = activity
        val allMonsters = MonsterMapping.getAllMonsters().sortedBy { it.name }

        val rootScroll = ScrollView(ctx).apply {
            isFillViewport = true
            setBackgroundColor(StudioTheme.bgBottom)
            setPadding(
                StudioTheme.dp(ctx, 14),
                StudioTheme.dp(ctx, 14),
                StudioTheme.dp(ctx, 14),
                StudioTheme.dp(ctx, 24)
            )
        }

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        rootScroll.addView(container)

        // Header card with banner art
        val headerCard = StudioTheme.createCard(ctx, bottomMarginDp = 16)
        headerCard.addView(
            TextView(ctx).apply {
                text = "✦ FANTASY MONSTER CATALOG"
                textSize = 21f
                typeface = StudioTheme.headingFont(ctx)
                setTextColor(StudioTheme.lanternGold)
                setShadowLayer(3f, 0f, 1.5f, StudioTheme.shadowColor)
                setPadding(0, 0, 0, StudioTheme.dp(ctx, 4))
            }
        )
        headerCard.addView(
            TextView(ctx).apply {
                text = "Explore all 67 composer instrument slots, inspect verified pitch ranges, and audition acoustic portraits."
                textSize = 14f
                typeface = StudioTheme.bodyFont(ctx)
                setTextColor(StudioTheme.mossMuted)
                setLineSpacing(2f, 1.05f)
            }
        )
        container.addView(headerCard)

        // Filter buttons row
        val filterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = StudioTheme.dp(ctx, 14) }
        }

        var currentFilter = "ALL"
        val filterButtons = mutableMapOf<String, Button>()

        fun updateFilterStyles(active: String) {
            filterButtons.forEach { (category, btn) ->
                val selected = category == active
                btn.background = if (selected) {
                    StudioTheme.crystalButtonDrawable(ctx, radiusDp = 10)
                } else {
                    StudioTheme.flatPillDrawable(ctx, StudioTheme.stoneElevated, StudioTheme.runeStroke, 10)
                }
                btn.setTextColor(if (selected) StudioTheme.inkDark else StudioTheme.parchmentText)
            }
        }

        val listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun populateList(filter: String) {
            listContainer.removeAllViews()
            val filtered = when (filter) {
                "MELODIC" -> allMonsters.filter { it.role == MonsterRole.MELODIC }
                "PERC" -> allMonsters.filter { it.role == MonsterRole.PERCUSSION || it.role == MonsterRole.PITCHED_PERCUSSION }
                "RARE" -> allMonsters.filter { it.name.contains("Rare") }
                else -> allMonsters
            }

            filtered.forEach { monster ->
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(
                        StudioTheme.dp(ctx, 12),
                        StudioTheme.dp(ctx, 12),
                        StudioTheme.dp(ctx, 12),
                        StudioTheme.dp(ctx, 12)
                    )
                    background = StudioTheme.carvedCardDrawable(
                        ctx,
                        topColor = StudioTheme.stoneTop,
                        bottomColor = StudioTheme.stoneBottom,
                        strokeColor = StudioTheme.runeStroke,
                        radiusDp = 14
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = StudioTheme.dp(ctx, 10) }
                }

                val crest = StudioTheme.createPortraitCrest(ctx, monster, sizeDp = 52)
                card.addView(crest)

                val textCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = StudioTheme.dp(ctx, 4)
                        marginEnd = StudioTheme.dp(ctx, 8)
                    }
                }
                textCol.addView(
                    TextView(ctx).apply {
                        text = monster.name
                        textSize = 17f
                        typeface = StudioTheme.headingFont(ctx)
                        setTextColor(StudioTheme.parchmentText)
                    }
                )
                textCol.addView(
                    TextView(ctx).apply {
                        text = "Family: ${monster.instrumentFamily.ifBlank { "vocal" }} • Role: ${monster.role.name}"
                        textSize = 12.5f
                        typeface = StudioTheme.bodyFont(ctx)
                        setTextColor(StudioTheme.runeTeal)
                    }
                )
                textCol.addView(
                    TextView(ctx).apply {
                        text = MonsterMapping.describePlayableRange(monster)
                        textSize = 12f
                        typeface = StudioTheme.bodyFont(ctx)
                        setTextColor(StudioTheme.mossMuted)
                    }
                )
                card.addView(textCol)

                val auditionBtn = Button(ctx).apply {
                    text = "▶ Audition"
                    isAllCaps = false
                    textSize = 13.5f
                    typeface = StudioTheme.bodyFont(ctx)
                    setTextColor(StudioTheme.parchmentText)
                    background = StudioTheme.flatPillDrawable(ctx, StudioTheme.stoneElevated, StudioTheme.goldStroke, 10)
                    minHeight = StudioTheme.dp(ctx, 48)
                    setPadding(StudioTheme.dp(ctx, 12), 0, StudioTheme.dp(ctx, 12), 0)
                    setOnClickListener { v ->
                        if (isHapticsEnabled()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        MonsterAudioEngine.playUiTap(ctx)

                        // Pulse animation on crest
                        val scaleX = ObjectAnimator.ofFloat(crest, View.SCALE_X, 1f, 1.15f, 1f)
                        val scaleY = ObjectAnimator.ofFloat(crest, View.SCALE_Y, 1f, 1.15f, 1f)
                        AnimatorSet().apply {
                            playTogether(scaleX, scaleY)
                            duration = 300
                            interpolator = DecelerateInterpolator()
                            start()
                        }

                        // Play sample
                        playMonsterSample(ctx, monster)
                    }
                }
                card.addView(auditionBtn)
                listContainer.addView(card)
            }
        }

        listOf("ALL" to "All (${allMonsters.size})", "MELODIC" to "Melodic", "PERC" to "Perc", "RARE" to "Rare").forEachIndexed { idx, (key, title) ->
            val btn = Button(ctx).apply {
                text = title
                isAllCaps = false
                textSize = 13.5f
                typeface = StudioTheme.bodyFont(ctx)
                minHeight = StudioTheme.dp(ctx, 48)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) leftMargin = StudioTheme.dp(ctx, 6)
                }
                setOnClickListener { v ->
                    if (isHapticsEnabled()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    MonsterAudioEngine.playUiTap(ctx)
                    currentFilter = key
                    updateFilterStyles(key)
                    populateList(key)
                }
            }
            filterButtons[key] = btn
            filterRow.addView(btn)
        }

        container.addView(filterRow)
        container.addView(listContainer)

        updateFilterStyles("ALL")
        populateList("ALL")

        AlertDialog.Builder(ctx)
            .setView(rootScroll)
            .setPositiveButton("Close", null)
            .create()
            .show()
    }

    private fun playMonsterSample(context: Context, monster: Monster) {
        // Use MonsterAudioEngine to audition a single note / sound for this monster
        val mockTrack = MidiTrackData(
            name = monster.name,
            program = monster.midiProgram,
            bank = (monster.midiBankSelectMsb shl 7),
            volume = 1.0f,
            posX = null,
            posY = null,
            flip = null,
            muted = 0,
            notes = listOf(MidiNote(pitch = 60, startTick = 0L, endTick = 480L))
        )
        MonsterAudioEngine.auditionTrack(
            context = context,
            trackIndex = 0,
            track = mockTrack,
            monster = monster,
            ticksPerBeat = 480,
            tempoBpm = 120
        )
    }
}
