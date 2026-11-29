package com.cyndyrfyrestudios.msmcmt

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Original procedural visual system for monsters in MSM Composer Toolkit.
 *
 * Generates custom, vector-sharp elemental avatars, monograms, and badges
 * without relying on ripped game bitmap assets.
 */
object MonsterVisuals {

    data class MonsterPalette(
        val bgStart: Int,
        val bgEnd: Int,
        val accentColor: Int,
        val monogram: String,
        val roleIcon: String
    )

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun getPalette(monster: Monster): MonsterPalette {
        val name = monster.name.trim()
        val role = monster.role
        val isPerc = role == MonsterRole.PERCUSSION

        // Generate distinctive 2-letter monogram from monster name
        val cleanName = name.replace("Rare ", "").replace("-", " ")
        val parts = cleanName.split(" ").filter { it.isNotBlank() }
        val monogram = if (parts.size >= 2) {
            "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
        } else if (cleanName.length >= 2) {
            cleanName.substring(0, 2).uppercase()
        } else {
            cleanName.take(1).uppercase()
        }

        val roleIcon = if (isPerc) "🥁" else "🎵"

        return when {
            name.contains("Rare") -> MonsterPalette(
                bgStart = rgb(120, 20, 60),
                bgEnd = rgb(70, 10, 35),
                accentColor = rgb(244, 63, 94),
                monogram = monogram,
                roleIcon = "✨"
            )
            // Seasonals
            monster.id in listOf("32", "33", "34", "49", "52") -> MonsterPalette(
                bgStart = rgb(180, 83, 9),
                bgEnd = rgb(120, 53, 15),
                accentColor = rgb(251, 191, 36),
                monogram = monogram,
                roleIcon = "⭐"
            )
            // Ethereals
            monster.id.toIntOrNull() in 267..281 -> MonsterPalette(
                bgStart = rgb(88, 28, 135),
                bgEnd = rgb(59, 7, 100),
                accentColor = rgb(192, 132, 252),
                monogram = monogram,
                roleIcon = "🔮"
            )
            // Percussion
            isPerc -> MonsterPalette(
                bgStart = rgb(154, 52, 18),
                bgEnd = rgb(103, 34, 12),
                accentColor = rgb(251, 146, 60),
                monogram = monogram,
                roleIcon = "🥁"
            )
            // Melodic Air / Cheerful
            name in listOf("Tweedle", "Dandidoo", "PomPom", "Hoola", "Quarrister") -> MonsterPalette(
                bgStart = rgb(13, 148, 136),
                bgEnd = rgb(15, 118, 110),
                accentColor = rgb(45, 212, 191),
                monogram = monogram,
                roleIcon = "🎵"
            )
            // Melodic Plant / Woodwind
            name in listOf("Potbelly", "Furcorn", "Reedling", "Spunge") -> MonsterPalette(
                bgStart = rgb(22, 101, 52),
                bgEnd = rgb(20, 83, 45),
                accentColor = rgb(74, 222, 128),
                monogram = monogram,
                roleIcon = "🌿"
            )
            // Melodic Water / Strings
            name in listOf("Toe Jammer", "Quibble", "Oaktopus", "Bowgart") -> MonsterPalette(
                bgStart = rgb(29, 78, 216),
                bgEnd = rgb(30, 58, 138),
                accentColor = rgb(96, 165, 250),
                monogram = monogram,
                roleIcon = "💧"
            )
            // Melodic Cold / Vocals
            name in listOf("Mammott", "Entbrat", "Deedge", "Riff") -> MonsterPalette(
                bgStart = rgb(71, 85, 105),
                bgEnd = rgb(30, 41, 59),
                accentColor = rgb(148, 163, 184),
                monogram = monogram,
                roleIcon = "❄️"
            )
            else -> MonsterPalette(
                bgStart = rgb(30, 41, 59),
                bgEnd = rgb(15, 23, 42),
                accentColor = rgb(52, 211, 153),
                monogram = monogram,
                roleIcon = roleIcon
            )
        }
    }

    /**
     * Creates an original, vector-sharp monster avatar component.
     */
    fun createAvatarView(
        context: Context,
        monster: Monster,
        sizeDp: Int = 48
    ): FrameLayout {
        val density = context.resources.displayMetrics.density
        val sizePx = (sizeDp * density).toInt()
        val cornerRadius = sizeDp * 0.28f * density

        val palette = getPalette(monster)

        val root = FrameLayout(context).apply {
            val bg = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(palette.bgStart, palette.bgEnd)
            ).apply {
                this.cornerRadius = cornerRadius
                setStroke((1.5f * density).toInt(), palette.accentColor)
            }
            background = bg
        }

        // Monogram text in center
        val monoView = TextView(context).apply {
            text = palette.monogram
            textSize = sizeDp * 0.36f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(3f, 0f, 1f, Color.argb(180, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(monoView)

        // Micro role badge in bottom right corner
        val badgeSize = (sizeDp * 0.38f * density).toInt()
        val badgeView = TextView(context).apply {
            text = palette.roleIcon
            textSize = sizeDp * 0.20f
            gravity = Gravity.CENTER
            val lp = FrameLayout.LayoutParams(badgeSize, badgeSize).apply {
                gravity = Gravity.BOTTOM or Gravity.END
            }
            layoutParams = lp
        }
        root.addView(badgeView)

        return root
    }
}
