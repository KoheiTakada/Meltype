// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import app.meltype.keyboard.layout.FlickDir
import app.meltype.keyboard.layout.FlickGesture
import app.meltype.keyboard.layout.TurnDir

/**
 * 12 キーのキーを押しているあいだの案内。押したキーの上に、キーと同じ大きさの面を十字に並べる
 * (iOS の日本語のフリック入力の案内と同じ形)。真ん中はタップで入る字、上下左右は弾いて入る字で、
 * いま離すと入る面を確定キーの色で塗る。折れで入る字は十字の斜めに、少し小さい面を離して置き、弾きと見分けられるようにする。
 *
 * 候補帯とキーの両方に重なるよう、その 2 つを入れた枠に重ねる。タッチは受けない (押しているキーの View が受け続ける)。
 * 面は平らにし、影を付けない (docs/dev/VISUAL_DESIGN.md)。下のキーと同じ色なので、輪郭の線で見分ける。
 */
class FlickGuideView(context: Context) : View(context) {
    private var guide: FlickGuide? = null
    private var offsetX = 0f
    private var offsetY = 0f
    private var palette = Palette.of(context)
    private val density = resources.displayMetrics.density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val corners = Path()
    private val cross = Path()
    private val highlight = Path()
    private val cell = RectF()
    private val fm = Paint.FontMetrics()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [next] の座標はキーの View のもの。[dx]・[dy] は、キーの View の左上のこの View での位置。 */
    fun show(next: FlickGuide?, dx: Float, dy: Float) {
        if (next == guide && dx == offsetX && dy == offsetY) return
        guide = next
        offsetX = dx
        offsetY = dy
        invalidate()
    }

    fun applyPalette(next: Palette) {
        if (palette != next) { palette = next; invalidate() }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean = false

    override fun onDraw(canvas: Canvas) {
        val g = guide ?: return
        val w = g.keyRight - g.keyLeft
        val h = g.keyBottom - g.keyTop
        // 十字の幅が収まるように左右をずらす (端の列のキー)。
        val left = (offsetX + g.keyLeft).coerceIn(w, (width - 2 * w).coerceAtLeast(w))
        val top = offsetY + g.keyTop
        val radius = 8f * density
        // 上の段のキーの上の面は候補帯に、下の段のキーの下の面はキーの下の余白に重なる (親は枠の外を切らない)。
        fun rect(dx: Int, dy: Int, inset: Float = 0f) = cell.set(
            left + dx * w + inset, top + dy * h + inset, left + (dx + 1) * w - inset, top + (dy + 1) * h - inset,
        )

        val arms = listOf(FlickDir.LEFT to (-1 to 0), FlickDir.RIGHT to (1 to 0), FlickDir.UP to (0 to -1), FlickDir.DOWN to (0 to 1))
            .filter { g.flicks[it.first] != null }
        // 十字の外形。面をつないだ形の角を丸める (つなぎ目に線が出ないよう、1 つの形にして塗る)。
        // CornerPathEffect は描くときにしか効かないので、丸めた形を getFillPath で取り出し、塗り・線・選んだ面の塗りで同じ形を使う。
        corners.reset()
        rect(0, 0); corners.addRect(cell, Path.Direction.CW)
        for ((_, d) in arms) { rect(d.first, d.second); corners.op(Path().apply { addRect(cell, Path.Direction.CW) }, Path.Op.UNION) }
        fill.pathEffect = CornerPathEffect(radius)
        cross.reset()
        fill.getFillPath(corners, cross)
        fill.pathEffect = null
        fill.color = palette.key
        canvas.drawPath(cross, fill)
        stroke.color = palette.outline
        stroke.strokeWidth = density
        canvas.drawPath(cross, stroke)

        // いま離すと入る面を塗る。外形の丸い角からはみ出さないよう、面と外形の重なりを塗る。
        val centerOn = g.gesture == FlickGesture.Tap
        fun fillCell() {
            highlight.reset()
            highlight.addRect(cell, Path.Direction.CW)
            highlight.op(cross, Path.Op.INTERSECT)
            fill.color = palette.pill
            canvas.drawPath(highlight, fill)
        }
        if (centerOn && g.center != null) { rect(0, 0); fillCell() }
        for ((dir, d) in arms) if (g.gesture == FlickGesture.Flick(dir)) { rect(d.first, d.second); fillCell() }

        g.center?.let { rect(0, 0); drawLabel(canvas, it, if (centerOn) palette.onPill else palette.text) }
        for ((dir, d) in arms) {
            rect(d.first, d.second)
            drawLabel(canvas, g.flicks.getValue(dir), if (g.gesture == FlickGesture.Flick(dir)) palette.onPill else palette.text)
        }

        // 折れの面。十字の腕と重ならないよう、斜めの位置に、内側へ縮めて離して置く。
        val inset = minOf(w, h) * 0.12f
        for ((dir, d) in listOf(TurnDir.LEFT_UP to (-1 to -1), TurnDir.RIGHT_UP to (1 to -1), TurnDir.LEFT_DOWN to (-1 to 1), TurnDir.RIGHT_DOWN to (1 to 1))) {
            val label = g.turns[dir] ?: continue
            val on = g.gesture == FlickGesture.Turn(dir)
            rect(d.first, d.second, inset)
            fill.color = if (on) palette.pill else palette.key
            canvas.drawRoundRect(cell, radius, radius, fill)
            if (!on) canvas.drawRoundRect(cell, radius, radius, stroke)
            drawLabel(canvas, label, if (on) palette.onPill else palette.text, small = true)
        }
    }

    private fun drawLabel(canvas: Canvas, label: String, color: Int, small: Boolean = false) {
        text.color = color
        // 字の大きさはキーの字と同じ (23dp)。面が低い横向きでは面に合わせて縮める。2 字以上 (いぇ・うぃ) は小さくする。
        val size = minOf(23f * density, cell.height() * 0.5f) * (if (label.length > 1) 0.7f else 1f) * (if (small) 0.8f else 1f)
        text.textSize = size
        text.getFontMetrics(fm)
        canvas.drawText(label, cell.centerX(), cell.centerY() - (fm.ascent + fm.descent) / 2, text)
    }
}
