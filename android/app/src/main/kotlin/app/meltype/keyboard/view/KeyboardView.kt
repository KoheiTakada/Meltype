// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.view

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.graphics.Rect
import app.meltype.keyboard.input.Direction
import app.meltype.keyboard.input.EnterKind
import app.meltype.keyboard.input.KeyRepeater
import app.meltype.keyboard.input.ShiftState
import app.meltype.keyboard.input.SoftKeyTapAcceptance
import app.meltype.keyboard.input.SpaceCursorGesture
import app.meltype.keyboard.input.TouchTracker
import app.meltype.keyboard.layout.Key
import app.meltype.keyboard.layout.KeyAction
import app.meltype.keyboard.layout.KeyboardLayout
import app.meltype.keyboard.layout.LayoutId
import app.meltype.keyboard.layout.Layouts
import app.meltype.keyboard.layout.FoldSplitLayout
import app.meltype.keyboard.layout.FlickDir
import app.meltype.keyboard.layout.Flick12
import app.meltype.keyboard.layout.Godan
import app.meltype.keyboard.layout.GodanGesture
import app.meltype.keyboard.layout.GodanKey
import app.meltype.keyboard.layout.GodanOutput
import app.meltype.keyboard.layout.TurnDir
import app.meltype.keyboard.layout.nearestKeyAt
import kotlin.math.roundToInt

interface KeyListener {
    fun onKey(action: KeyAction, direction: Direction, timeMs: Long)

    /** 文字の配列で空白キーが長押しされた。言語のメニューを出したら true（出さなければ、カーソルを動かす状態に入る）。 */
    fun onSpaceLanguageMenu(x: Float, y: Float): Boolean = false

    /** A space long-press retains the original pointer stream; hover is tracked here. */
    fun onSpaceLanguageMenuMove(x: Float, y: Float) = Unit
    fun onSpaceLanguageMenuRelease(x: Float, y: Float) = Unit
    fun onSpaceLanguageMenuCancel() = Unit

    fun onCursorModeStart(): Boolean

    /** ← → が文節を選ぶ・伸び縮みさせるか (未確定の文字があるか)。そのあいだは繰り返しを遅くする。 */
    fun cursorMovesClause(): Boolean = false

    /** カーソルを [steps] 文字動かす（右が正）。 */
    fun onCursorMove(steps: Int)

    /** 5 段・12 キーのキーを押しているあいだの案内。null で消す。 */
    fun onGodanGuide(guide: GodanGuide?) = Unit
}

/**
 * 5 段・12 キーのキーの案内。[keyLeft]〜[keyBottom] は押したキーの枠 (この View の座標)。
 * [slide] があれば、滑らせて入る文字だけを出す。なければ [center] と弾く向きの文字を十字に並べ、
 * 折れで入る文字 [turns] を四隅に置き、いま離すと起きる [gesture] の字を強調する。
 * 割り当ての無い折れのときは、どれも強調しない (何も入らない)。
 */
data class GodanGuide(
    val keyLeft: Float,
    val keyTop: Float,
    val keyRight: Float,
    val keyBottom: Float,
    val center: String?,
    val flicks: Map<FlickDir, String>,
    val turns: Map<TurnDir, String>,
    val gesture: GodanGesture,
    val slide: String?,
)

/**
 * QWERTY配列を描き、タッチを入力キーに変換する。
 * 入力内容の判断はこのクラスでは行わない。
 */
class KeyboardView(context: Context) : View(context) {
    /** The mode selected by the IME is not overwritten by fold/unfold reflow. */
    private var sourceLayout: KeyboardLayout = Layouts.romaji
    private var displayedLayout: KeyboardLayout = Layouts.romaji
    var layout: KeyboardLayout
        get() = displayedLayout
        set(value) {
            sourceLayout = value
            reflow(width)
            cancelTouch()
            godanVoice = 0
            requestLayout()
            invalidate()
        }
    var shift: ShiftState = ShiftState.Off
        set(value) { field = value; rebuildFaces(); invalidate() }

    /** 確定キーが何をするか。キーの絵を決める。 */
    var enterKind: EnterKind = EnterKind.NEWLINE
        set(value) { field = value; rebuildFaces(); invalidate() }

    /** 数字・記号の配列の戻るキーの行き先。キーに書く文字を決める。 */
    var backTarget: LayoutId = LayoutId.ROMAJI
        set(value) { field = value; rebuildFaces(); invalidate() }
    var listener: KeyListener? = null

    private var palette = Palette.of(context)
    private val density = resources.displayMetrics.density

    private var metrics = KeyboardHeights.forViewport(
        resources.configuration.screenWidthDp.toFloat(), KeyboardHeights.viewportHeightDp(resources),
    )
    private val gapPx: Float get() = (metrics.gapDp * density).roundToInt().toFloat()
    internal val keyRadiusPx: Float get() = metrics.keyRadiusDp * density
    private val outerSidePx: Float get() = metrics.sideDp * density
    private val outerEdgePx: Float get() = metrics.edgeDp * density

    // 履歴も、計測済みのキーと同じ左右位置から一覧を描く。
    internal val keySideInsetPx: Int get() = keyLeftPx(0f).roundToInt()

    /** Update layout and hit geometry from the same measured viewport. */
    private fun reflow(widthPx: Int) {
        val widthDp = if (widthPx > 0) widthPx / density
                      else resources.configuration.screenWidthDp.toFloat()
        val heightDp = KeyboardHeights.viewportHeightDp(resources)
        val nextMetrics = KeyboardHeights.forViewport(widthDp, heightDp)
        val nextLayout = FoldSplitLayout.forWindow(
            sourceLayout, widthDp, heightDp,
            resources.configuration.smallestScreenWidthDp,
        )
        if (nextMetrics != metrics || nextLayout !== displayedLayout) {
            metrics = nextMetrics
            displayedLayout = nextLayout
            updateCells()
            rebuildFaces()
            invalidate()
        }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val repeater = KeyRepeater({ d, t -> handler.postDelayed(t, d) }, { handler.removeCallbacksAndMessages(null) })

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val iconFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fm = Paint.FontMetrics()
    private val glyphBounds = Rect()
    private val rect = RectF()

    /** キーごとの、書く文字と、絵の形（絵のないキーは null）。配列・大きさ・⇧・確定キーの種類が変わったときに作り直す。 */
    private var labels: Array<String> = emptyArray()
    private var strokes: Array<Path?> = emptyArray()
    private var fills: Array<Path?> = emptyArray()

    private var cellW = 1f
    private var cellH = 1f

    var hapticEnabled: Boolean = true
        set(value) {
            field = value
            // The setting is independent of the system's dark/light preference.
            isHapticFeedbackEnabled = value
        }
    private var spaceMenuOpened = false
    private var pressed: Key? = null
    private var downX = 0f
    private var downY = 0f

    private val cursorGesture = SpaceCursorGesture(SpaceCursorGesture.STEP_DP * density)
    private val longPress = Runnable {
        val k = pressed
        if (k == null || k.action != KeyAction.Space || !holds(k)) return@Runnable
        if (!cursorGesture.longPress(SystemClock.uptimeMillis())) return@Runnable
        // 文字の配列では言語のメニュー。メニューを出さないとき (変換中) は、ほかの配列と同じくカーソルを動かす。
        if (layout.id.isLetters && listener?.onSpaceLanguageMenu(downX, downY) == true) {
            spaceMenuOpened = true
            KeyFeedback.play(this, hapticEnabled, KeyFeedback.Kind.LONG_PRESS)
            cursorGesture.cancel()
            return@Runnable
        }
        if (listener?.onCursorModeStart() == true) {
            KeyFeedback.play(this, hapticEnabled, KeyFeedback.Kind.LONG_PRESS)
        } else {
            cursorGesture.cancel()   // 離したときに、ふつうの空白キーとして働く。
        }
    }

    init { rebuildFaces() }

    private fun rebuildFaces() {
        val keys = layout.keys
        if (labels.size != keys.size) {
            labels = Array(keys.size) { "" }
            strokes = arrayOfNulls(keys.size)
            fills = arrayOfNulls(keys.size)
        }
        for (i in keys.indices) {
            val k = keys[i]
            labels[i] = when (k.action) {
                is KeyAction.Text, is KeyAction.Romaji -> shift.apply(k.label)
                KeyAction.Back -> Layouts.backLabel(backTarget)
                else -> k.label
            }
            val icon = keyIcon(k.action, shift, enterKind)
            if (icon == null) {
                strokes[i] = null; fills[i] = null
                continue
            }
            val stroke = strokes[i] ?: Path().also { strokes[i] = it }
            val fillPath = fills[i] ?: Path().also { fills[i] = it }
            keyRect(k, rect)
            val size = minOf(ICON_DP * density, rect.height() * 0.3f, rect.width() * 0.3f)
            KeyIcons.build(icon, rect.centerX(), rect.centerY(), size, stroke, fillPath)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        reflow(availableWidth)
        setMeasuredDimension(
            availableWidth,
            (metrics.keysHeightDp(layout.rows) * density + 2f * outerEdgePx).toInt(),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        reflow(w)
        updateCells()
        rebuildFaces()
    }

    internal fun applyPalette(next: Palette) {
        if (palette != next) {
            palette = next
            invalidate()
        }
    }

    /** 画面が回ったら、作り直されなくても、その向きの高さで測り直す。 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPalette(Palette.of(newConfig))
        hapticEnabled = app.meltype.keyboard.Settings(context).hapticEnabled
        invalidate()
        cancelTouch()
        layout = sourceLayout
        requestLayout()
    }

    /** 列数・行数が変わると、View の大きさが同じでもセルの大きさが変わる。 */
    private fun updateCells() {
        if (width <= 0 || height <= 0) return
        cellW = (width - 2f * outerSidePx).coerceAtLeast(1f) / layout.columns
        cellH = (height - 2f * outerEdgePx).coerceAtLeast(1f) / layout.rows
    }

    override fun onDraw(canvas: Canvas) {
        // IME container owns the translucent background; do not paint an opaque slab.
        val keys = layout.keys
        for (i in keys.indices) {
            val k = keys[i]
            keyRect(k, rect)
            val isPressed = k === pressed
            val action = k.action
            val isPill = action == KeyAction.Enter
            val godan = (action as? KeyAction.Godan)?.key
            val voiceKey = godan?.voiceTap == true
            val isChar = action is KeyAction.Text || action is KeyAction.Romaji || action == KeyAction.Space || (godan != null && !voiceKey)
            fill.color = when {
                isPill -> if (isPressed) palette.pillPressed else palette.pill
                isChar -> if (isPressed) palette.keyPressed else palette.key
                // 濁点を付ける状態のあいだは、押しているときと同じ色にする (シフトのように、次のキーに効くことを示す)。
                else -> if (isPressed || (voiceKey && godanVoice > 0)) palette.functionKeyPressed else palette.functionKey
            }
            canvas.drawRoundRect(rect, keyRadiusPx, keyRadiusPx, fill)

            val foreground = if (isPill) palette.onPill else palette.text
            val stroke = strokes[i]
            val fillPath = fills[i]
            if (action == KeyAction.Space && (layout.id.isLetters || layout.id == LayoutId.SYMBOLS || layout.id == LayoutId.SYMBOLS2)) {
                // 12 キーは英語モードのキーに今のモードを書くので、空白には書かない。
                if (layout.id.isJapanese && layout.id != LayoutId.FLICK12) {
                    textPaint.color = palette.subText
                    textPaint.textAlign = Paint.Align.RIGHT
                    textPaint.textSize = 11f * density
                    canvas.drawText("あ", rect.right - 10f * density, rect.bottom - 7f * density, textPaint)
                    textPaint.textAlign = Paint.Align.CENTER
                }
                // 5 段・12 キーの空白は幅の狭いキーで、空白と分かる手がかりが無いので、アイコンも描く。
                if (!layout.id.isGesture) continue
            }
            if (stroke != null && fillPath != null) {
                iconStroke.color = foreground
                iconFill.color = foreground
                canvas.drawPath(stroke, iconStroke)
                canvas.drawPath(fillPath, iconFill)
            } else if (godan != null) {
                drawGodanKey(canvas, godan, labels[i], rect, foreground)
            } else if (action == KeyAction.Language && (layout.id == LayoutId.FLICK12 || layout.id == LayoutId.FLICK12_EN || layout.id == LayoutId.FLICK12_SYM)) {
                drawModeKey(canvas, labels[i], rect, foreground)
            } else {
                val label = labels[i]
                textPaint.color = foreground
                textPaint.textSize = density * when {
                    label.length > 1 -> if (rect.width() < NARROW_KEY_DP * density) 12.5f else 15f
                    else -> 23f
                }
                textPaint.getFontMetrics(fm)
                canvas.drawText(label, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2, textPaint)
            }
        }
    }

    /**
     * 5 段・12 キーのキー。真ん中に名前、弾く向きに小さく入るもの、右上に長押しの英字を書く。
     * 12 キーの子音のキーは、左上に左→上 (゛)、右上に右→上 (゜)、左下に左→下 (数字) で入る字を書き、弾く向きの字は書かない。
     * 弾く向きの母音はどの子音のキーでも同じで、A のキーに書いてある。全部書くと 1 つのキーに小さい字が 7 つになり読めない。
     * 隅の 3 字は向きごとに離れた位置にあり、5 段の子音のキー (弾く向きの 4 字と長押しの英字) より少ない。
     * A のキーは弾く向きの母音を書き、数字は左下の隅に書く (左の I と重ならないよう、下の段の高さに書く)。
     */
    private fun drawGodanKey(canvas: Canvas, key: GodanKey, label: String, r: RectF, color: Int) {
        val main = if (key.voiceTap && godanVoice == 2) "゜" else label
        // 文字と余白はキーの高さに合わせて縮める。横長の画面の 5 段はキーが低く、決まった大きさでは真ん中の字と上下の字が重なる。
        // 縦向きのキー (高さ約 51dp) では、上限の 23dp・10dp・6dp のまま。
        val h = r.height()
        val hintSize = minOf(density * 10f, h * 0.2f)
        val inset = minOf(6f * density, h * 0.12f)
        textPaint.textSize = hintSize
        textPaint.getFontMetrics(fm)
        textPaint.getTextBounds("0", 0, 1, glyphBounds)
        // 上下の小さい字が占める帯。上は字の枠の上端まで、下は数字の上端まで。真ん中の字はその間に 1.5dp ずつ空けて収める。
        val band = inset + maxOf(-fm.ascent, fm.descent + glyphBounds.height())
        val room = h - 2 * band - 3f * density
        textPaint.color = color
        val low = h * 0.46f < density * 23f
        textPaint.textSize = if (low) h * 0.46f else density * 23f
        // 字の形の中心をキーの中心に置く。゛・゜・、は字の枠の端に寄った形なので、
        // 字の枠で中心を取ると上の弾く向きの小さい字に重なる。
        textPaint.getTextBounds(main, 0, main.length, glyphBounds)
        // 縦向きのキーより低いときだけ、上下の帯の間に収まるまで縮める。
        if (low && glyphBounds.height() > room && room > 0f) {
            textPaint.textSize *= room / glyphBounds.height()
            textPaint.getTextBounds(main, 0, main.length, glyphBounds)
        }
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(main, r.centerX() - glyphBounds.exactCenterX(), r.centerY() - glyphBounds.exactCenterY(), textPaint)
        textPaint.color = palette.subText
        textPaint.textSize = hintSize
        val mid = -(fm.ascent + fm.descent) / 2
        key.turns?.let { turns ->
            val top = r.top + inset - fm.ascent
            val bottom = r.bottom - inset - fm.descent
            turns[TurnDir.LEFT_UP]?.let { textPaint.textAlign = Paint.Align.LEFT; canvas.drawText(it.label, r.left + inset, top, textPaint) }
            turns[TurnDir.RIGHT_UP]?.let { textPaint.textAlign = Paint.Align.RIGHT; canvas.drawText(it.label, r.right - inset, top, textPaint) }
            turns[TurnDir.LEFT_DOWN]?.let { textPaint.textAlign = Paint.Align.LEFT; canvas.drawText(it.label, r.left + inset, bottom, textPaint) }
        }
        if (key.turns == null || key.consonant == null) for ((dir, out) in key.flicks) {
            // 子音のキーで母音を弾く割り当てでは、母音だけを書く (KI ではなく I)。
            // 母音のキー (12 キーの a) は、かなではなく送る英字を小文字で書く。
            val hint = when {
                key.consonant != null && out.text.length == 2 && out.text[0] == key.consonant -> out.text.drop(1).uppercase()
                key.vowel != null && out.text.length == 1 && out.text[0].isLetter() -> out.text
                else -> out.label
            }
            val (x, y) = when (dir) {
                FlickDir.LEFT -> r.left + inset to r.centerY() + mid
                FlickDir.RIGHT -> r.right - inset to r.centerY() + mid
                FlickDir.UP -> r.centerX() to r.top + inset - fm.ascent
                FlickDir.DOWN -> r.centerX() to r.bottom - inset - fm.descent
            }
            textPaint.textAlign = when (dir) { FlickDir.LEFT -> Paint.Align.LEFT; FlickDir.RIGHT -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            canvas.drawText(hint, x, y, textPaint)
        }
        key.long?.let {
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(it.label, r.right - inset, r.top + inset - fm.ascent, textPaint)
        }
        textPaint.textAlign = Paint.Align.CENTER
    }

    /**
     * 12 キーの英語モードのキー。今のモードの字 ([current]) を大きく、切り替わる先の字を小さく薄く並べる。
     * どちらか 1 字だけでは、今のモードを書いたのか、押すと切り替わる先を書いたのかが分からない。
     */
    private fun drawModeKey(canvas: Canvas, current: String, r: RectF, color: Int) {
        val other = if (current == "a") "あ" else "a"
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = color
        textPaint.textSize = minOf(21f * density, r.height() * 0.42f)
        textPaint.getFontMetrics(fm)
        canvas.drawText(current, r.centerX() - r.width() * 0.12f, r.centerY() - (fm.ascent + fm.descent) / 2, textPaint)
        textPaint.color = palette.subText
        textPaint.textSize = minOf(13f * density, r.height() * 0.26f)
        textPaint.getFontMetrics(fm)
        canvas.drawText(other, r.centerX() + r.width() * 0.18f, r.centerY() - (fm.ascent + fm.descent) / 2, textPaint)
    }

    /** A QA touch uses the painted key's actual geometry, including margins and fold reflow. */
    internal fun keyCenterForSmokeTest(k: Key): Pair<Float, Float> {
        val bounds = RectF()
        keyRect(k, bounds)
        return bounds.centerX() to bounds.centerY()
    }

    private fun keyLeftPx(columnStartPx: Float): Float = outerSidePx + columnStartPx + gapPx / 2

    private fun keyRect(k: Key, out: RectF) {
        out.set(
            keyLeftPx(k.col * cellW),
            outerEdgePx + k.row * cellH + gapPx / 2,
            outerSidePx + (k.col + k.width) * cellW - gapPx / 2,
            outerEdgePx + (k.row + k.rowSpan) * cellH - gapPx / 2,
        )
    }

    private fun keyAtPoint(x: Float, y: Float): Key? {
        val unitX = (x - outerSidePx) / cellW
        val unitY = (y - outerEdgePx) / cellH
        if (x < outerSidePx || x >= width - outerSidePx ||
            y < outerEdgePx || y >= height - outerEdgePx) return null
        if ((layout.id == LayoutId.ROMAJI || layout.id == LayoutId.QWERTY) &&
            displayedLayout !== sourceLayout &&
            FoldSplitLayout.isDeadZone(unitX, layout.columns)) return null
        return layout.nearestKeyAt(unitX, unitY)
    }

    private fun fire(action: KeyAction, direction: Direction, time: Long) {
        if (!Godan.keepsVoice(action)) resetGodanVoice()
        listener?.onKey(action, direction, time)
    }

    /** 濁点を押した状態を取り消す。欄の移動・候補の選択・パネルの開閉でも IME から呼ぶ。 */
    fun resetGodanVoice() {
        if (godanVoice != 0) { godanVoice = 0; invalidate() }
    }

    private val tracker = TouchTracker()

    /** [k] の押下が、いまも続いているか。繰り返しと長押しは、時刻が来るたびにこれを確かめる。 */
    private fun holds(k: Key): Boolean = pressed === k && tracker.tracking && isAttachedToWindow && isShown

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                releaseTouch()
                trackedPointer = event.getPointerId(0)
                tracker.down(event.getPointerId(0), event.x, event.y, fresh = true)
                if (!startPress(event.x, event.y, event.eventTime)) { tracker.cancel(); return false }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // A second finger cancels this one-finger selection gesture.
                if (spaceMenuOpened) { cancelTouch(); return true }
                val i = event.actionIndex
                val outcome = tracker.down(event.getPointerId(i), event.getX(i), event.getY(i), fresh = false)
                if (outcome == TouchTracker.Outcome.COMPLETE_THEN_START) {
                    finishPress(tracker.completeX, tracker.completeY, event.eventTime)
                }
                // 完了させたキーの動作が配列や画面を切り替えると、その中でタッチが取り消される。そのときは押下を始めない。
                if (tracker.tracking) {
                    trackedPointer = event.getPointerId(i)
                    startPress(event.getX(i), event.getY(i), event.eventTime)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    if (tracker.move(event.getPointerId(i), event.getX(i), event.getY(i))) {
                        addHistory(event, i)
                        movePress(event.getX(i), event.getY(i))
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = event.actionIndex
                if (event.getPointerId(i) == trackedPointer) addHistory(event, i)
                if (tracker.up(event.getPointerId(i), event.getX(i), event.getY(i)) == TouchTracker.Outcome.COMPLETE) {
                    finishPress(tracker.completeX, tracker.completeY, event.eventTime)
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelTouch()
        }
        return true
    }

    private fun startPress(x: Float, y: Float, time: Long): Boolean {
        val k = keyAtPoint(x, y)
        pressed = k
        if (k == null) return false
        downX = x; downY = y
        lastX = x; lastY = y
        downTime = time
        strokeCount = 0
        addPoint(x, y)
        KeyFeedback.play(this, hapticEnabled, KeyFeedback.Kind.TAP)
        val action = k.action
        when {
            action is KeyAction.Godan -> {
                godanLongFired = false
                postDelayed(godanLongPress, ViewConfiguration.getLongPressTimeout().toLong())
                showGodanGuide(k, action.key, x, y, time)
            }
            action.repeats -> {
                // ← → は、空白キーの長押しで動かすときと同じく、押すたびに動かし始めの位置を読み直す。
                if (action is KeyAction.Arrow) listener?.onCursorModeStart()
                repeater.start({ holds(k) }, { repeatPace(action) }) { fire(action, Direction.TAP, SystemClock.uptimeMillis()) }
            }
            action == KeyAction.Space -> {
                cursorGesture.down(x, y, slopPx = cellW * k.width / 4, timeMs = time)
                postDelayed(longPress, SpaceCursorGesture.LONG_PRESS_MS)
            }
        }
        invalidate()
        return true
    }

    /**
     * 文節を選んでいる間の ← → は、最初の 1 回から繰り返しが始まるまでを Android の長押しの時間 (既定 400 ms。
     * ユーザー補助の「長押しの時間」で長くした人にはその長さ) にし、軽く押したつもりで 2 段動かないようにする。
     * 未確定の文字が無いときのカーソル移動と削除キーは、今までどおり [KeyRepeater.KEY]。
     */
    private fun repeatPace(action: KeyAction): KeyRepeater.Pace =
        if (action is KeyAction.Arrow && listener?.cursorMovesClause() == true) {
            KeyRepeater.Pace(ViewConfiguration.getLongPressTimeout().toLong(), KeyRepeater.CLAUSE_REPEAT_MS)
        } else {
            KeyRepeater.KEY
        }

    /** 押している指が動いた。案内の向きが変わったときだけ、案内を描き直す（この View は描き直さない）。 */
    private fun movePress(x: Float, y: Float) {
        val k = pressed ?: return
        if (k.action == KeyAction.Space && spaceMenuOpened) {
            listener?.onSpaceLanguageMenuMove(x, y)
            return
        }
        lastX = x; lastY = y
        when (val action = k.action) {
            KeyAction.Space -> {
                val steps = cursorGesture.move(x, y)
                if (steps != 0) { resetGodanVoice(); listener?.onCursorMove(steps) }
            }
            is KeyAction.Godan -> showGodanGuide(k, action.key, x, y, SystemClock.uptimeMillis())
            else -> Unit
        }
    }

    /** 押しているキーを (x, y) で指を離したものとして完了させる。 */
    private fun finishPress(x: Float, y: Float, time: Long) {
        addPoint(x, y)
        val k = pressed
        if (k != null) {
            val action = k.action
            when {
                action is KeyAction.Godan -> finishGodan(k, action.key, x, y, time)
                action.repeats -> repeater.stop()
                // カーソルを動かしたあとは、空白を入れない。
                action == KeyAction.Space && spaceMenuOpened -> {
                    // Clear before the callback: switching layouts cancels the active touch.
                    spaceMenuOpened = false
                    listener?.onSpaceLanguageMenuRelease(x, y)
                }
                action == KeyAction.Space && cursorGesture.end() -> Unit
                SoftKeyTapAcceptance.shouldCommit(
                    sameKey = keyAtPoint(x, y) === k,
                    textKey = action is KeyAction.Romaji || action is KeyAction.Text || action == KeyAction.Space,
                    downX = downX,
                    downY = downY,
                    upX = x,
                    upY = y,
                    keyWidthPx = cellW * k.width,
                    rowHeightPx = cellH * k.rowSpan,
                ) -> fire(action, Direction.TAP, time)
            }
        }
        releaseTouch()
    }

    // ---- 5 段 ----

    /** 濁点のキーを押した回数 (0〜2)。次の子音のキーで使い、文字を送ったら 0 に戻す。 */
    private var godanVoice = 0
    private var downTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var godanLongFired = false
    private var godanGuide: GodanGuide? = null

    /** 長押しの時間が来たら、案内を長押しのものに替える (指を止めたまま離すと長押し)。 */
    private val godanLongPress = Runnable {
        val k = pressed ?: return@Runnable
        val key = (k.action as? KeyAction.Godan)?.key ?: return@Runnable
        if (!holds(k)) return@Runnable
        // 指が動いて弾く・滑らせるに移っていたら、長押しにしない (振動も鳴らさない)。
        if (godanGesture(k, key, lastX, lastY, SystemClock.uptimeMillis()) != GodanGesture.Hold) return@Runnable
        godanLongFired = true
        if (key.long != null) KeyFeedback.play(this, hapticEnabled, KeyFeedback.Kind.LONG_PRESS)
        showGodanGuide(k, key, lastX, lastY, SystemClock.uptimeMillis())
    }

    private fun godanGesture(k: Key, key: GodanKey, x: Float, y: Float, time: Long): GodanGesture {
        val w = cellW * k.width
        val tapRadius = minOf(w, cellH * k.rowSpan) / 4f
        val vowel = Godan.slideVowel(layout, key, (x - outerSidePx) / cellW, (y - outerEdgePx) / cellH)
            ?.takeIf { keyAtPoint(x, y) !== k }
        val turn = if (key.turns != null) Flick12.turn(strokeX, strokeY, strokeCount, tapRadius) else null
        return GodanGesture.classify(
            dx = x - downX, dy = y - downY, tapRadius = tapRadius,
            heldMs = time - downTime, longMs = ViewConfiguration.getLongPressTimeout().toLong(), slideVowel = vowel, turn = turn,
        )
    }

    // 押してから離すまでの、押している指の道筋 (折れの判定に使う)。
    private var strokeX = FloatArray(64)
    private var strokeY = FloatArray(64)
    private var strokeCount = 0
    private var trackedPointer = -1

    private fun addPoint(x: Float, y: Float) {
        if (strokeCount == strokeX.size) {
            strokeX = strokeX.copyOf(strokeCount * 2)
            strokeY = strokeY.copyOf(strokeCount * 2)
        }
        strokeX[strokeCount] = x
        strokeY[strokeCount] = y
        strokeCount++
    }

    /**
     * 前の MotionEvent から後の点 (historical) を足す。Android は速く動かすと点を 1 つの MotionEvent にまとめるので、
     * 最後の点だけでは、速い折れの角が抜ける (機種のまとめ方で結果が変わる)。最後の点 (今の位置) は呼んだ側の処理で足す。
     */
    private fun addHistory(event: MotionEvent, i: Int) {
        for (h in 0 until event.historySize) addPoint(event.getHistoricalX(i, h), event.getHistoricalY(i, h))
        if (event.actionMasked == MotionEvent.ACTION_MOVE) addPoint(event.getX(i), event.getY(i))
    }

    private fun showGodanGuide(k: Key, key: GodanKey, x: Float, y: Float, time: Long) {
        val gesture = godanGesture(k, key, x, y, time).let {
            // 長押しは離したときに決まる。時間が来る前は、止めていてもタップとして見せる。
            if (it == GodanGesture.Hold && !godanLongFired) GodanGesture.Tap else it
        }
        keyRect(k, rect)
        val guide = when (gesture) {
            is GodanGesture.Slide -> GodanGuide(rect.left, rect.top, rect.right, rect.bottom, null, emptyMap(), emptyMap(), gesture,
                (Godan.output(key, gesture, godanVoice) as? GodanOutput.Type)?.let(::guideLabel))
            else -> {
                val center = when (val out = Godan.output(key, if (gesture == GodanGesture.Hold) GodanGesture.Hold else GodanGesture.Tap, godanVoice)) {
                    is GodanOutput.Type -> guideLabel(out)
                    // 離したときの状態を見せる。゜ の状態で押すと取り消しになる。
                    GodanOutput.Voice -> when (godanVoice) { 0 -> "゛"; 1 -> "゜"; else -> "解除" }
                    null -> null
                }
                val flicks = FlickDir.entries.mapNotNull { d ->
                    (Godan.output(key, GodanGesture.Flick(d), godanVoice) as? GodanOutput.Type)?.let { d to guideLabel(it) }
                }.toMap()
                val turns = key.turns.orEmpty().mapValues { (_, out) -> guideLabel(out) }
                GodanGuide(rect.left, rect.top, rect.right, rect.bottom, center, flicks, turns, gesture, null)
            }
        }
        if (guide != godanGuide) { godanGuide = guide; listener?.onGodanGuide(guide) }
    }

    /** シフト中は、かなではなく実際に送る英字 (Ka・KA) を見せる。 */
    private fun guideLabel(out: GodanOutput.Type): String = if (shift == ShiftState.Off) out.label else shift.applyToStroke(out.text)

    private fun finishGodan(k: Key, key: GodanKey, x: Float, y: Float, time: Long) {
        applyGodan(Godan.output(key, godanGesture(k, key, x, y, time), godanVoice), time)
    }

    private fun applyGodan(out: GodanOutput?, time: Long) {
        when (out) {
            GodanOutput.Voice -> { godanVoice = (godanVoice + 1) % 3; invalidate() }
            is GodanOutput.Type -> {
                resetGodanVoice()
                fire(KeyAction.Typed(out.text), Direction.TAP, time)
            }
            null -> Unit
        }
    }

    // ---- 読み上げ (5 段・12 キーだけ) ----
    // TalkBack では、触れたキーの名前を読み上げ、ダブルタップでタップと同じ文字を送る。弾く・滑らせる操作は TalkBack が受け取るので使えない。

    private var a11yFocused = View.NO_ID
    private var a11yHovered = View.NO_ID

    private val godanAccessibility = object : AccessibilityNodeProvider() {
        // obtain は API 30 で非推奨になったが、代わりのコンストラクターは API 30 から。minSdk 26 の端末でも動くよう obtain を使う。
        @Suppress("DEPRECATION")
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            if (virtualViewId == View.NO_ID) {
                val info = AccessibilityNodeInfo.obtain(this@KeyboardView)
                onInitializeAccessibilityNodeInfo(info)
                for (i in layout.keys.indices) info.addChild(this@KeyboardView, i)
                return info
            }
            val k = layout.keys.getOrNull(virtualViewId) ?: return null
            val info = AccessibilityNodeInfo.obtain(this@KeyboardView, virtualViewId)
            info.packageName = context.packageName
            info.className = "android.widget.Button"
            info.setParent(this@KeyboardView)
            info.contentDescription = k.name
            keyRect(k, rect)
            val bounds = Rect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            info.setBoundsInParent(bounds)
            val loc = IntArray(2).also(::getLocationOnScreen)
            bounds.offset(loc[0], loc[1])
            info.setBoundsInScreen(bounds)
            info.isEnabled = true
            info.isVisibleToUser = true
            info.isClickable = true
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            info.isAccessibilityFocused = a11yFocused == virtualViewId
            info.addAction(if (a11yFocused == virtualViewId) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            return info
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: android.os.Bundle?): Boolean {
            if (virtualViewId == View.NO_ID) return performAccessibilityAction(action, arguments)
            val k = layout.keys.getOrNull(virtualViewId) ?: return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    a11yFocused = virtualViewId
                    sendKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED); true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (a11yFocused == virtualViewId) a11yFocused = View.NO_ID
                    sendKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED); true
                }
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    val time = SystemClock.uptimeMillis()
                    when (val a = k.action) {
                        is KeyAction.Godan -> applyGodan(Godan.output(a.key, GodanGesture.Tap, godanVoice), time)
                        is KeyAction.Arrow -> { listener?.onCursorModeStart(); fire(a, Direction.TAP, time) }
                        else -> fire(a, Direction.TAP, time)
                    }
                    sendKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED); true
                }
                else -> false
            }
        }
    }

    private fun sendKeyEvent(id: Int, type: Int) {
        val k = layout.keys.getOrNull(id) ?: return
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return
        if (!am.isEnabled) return
        val event = AccessibilityEvent(type)
        event.packageName = context.packageName
        event.className = "android.widget.Button"
        event.contentDescription = k.name
        event.setSource(this, id)
        parent?.requestSendAccessibilityEvent(this, event)
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? =
        if (layout.id.isGesture) godanAccessibility else super.getAccessibilityNodeProvider()

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val am = context.getSystemService(AccessibilityManager::class.java)
        if (!layout.id.isGesture || am == null || !am.isTouchExplorationEnabled) return super.dispatchHoverEvent(event)
        val k = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else keyAtPoint(event.x, event.y)
        val id = k?.let { layout.keys.indexOf(it) } ?: View.NO_ID
        if (id != a11yHovered) {
            if (a11yHovered != View.NO_ID) sendKeyEvent(a11yHovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            a11yHovered = id
            if (id != View.NO_ID) sendKeyEvent(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        return true
    }

    /** 押し続け・案内・カーソルの移動を止める。何も入力しない。 */
    fun cancelTouch() { tracker.cancel(); releaseTouch() }

    private fun releaseTouch() {
        if (spaceMenuOpened) listener?.onSpaceLanguageMenuCancel()
        spaceMenuOpened = false
        repeater.stop()
        removeCallbacks(longPress)
        removeCallbacks(godanLongPress)
        if (godanGuide != null) { godanGuide = null; listener?.onGodanGuide(null) }
        cursorGesture.cancel()
        if (pressed != null) { pressed = null; invalidate() }
    }

    /** 見えなくなったら（絵文字の画面との入れ替え、キーボードを閉じる）、押下を続けない。 */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) cancelTouch()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) cancelTouch()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        hapticEnabled = app.meltype.keyboard.Settings(context).hapticEnabled
        applyPalette(Palette.of(context))
    }

    override fun onDetachedFromWindow() {
        cancelTouch()
        super.onDetachedFromWindow()
    }

    companion object {
        /** かなのキーの文字の大きさ。フリックの案内も、選んでいない向きはこの大きさで書く。 */

        /** 絵の大きさ（中心から端まで）。 */
        private const val ICON_DP = 10.5f

        /** これより狭いキー（かな配列の、幅が半分のキー）には、文字を小さく書く。 */
        private const val NARROW_KEY_DP = 56f
    }
}
