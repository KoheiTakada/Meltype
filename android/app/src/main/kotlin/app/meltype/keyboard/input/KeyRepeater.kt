// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.input

/**
 * 押し続けの繰り返し。すぐ1回、[Pace.firstMs] 後から [Pace.repeatMs] ごと (既定は 400 ms 後から 50 ms ごと)。
 * 間隔は予約するたびに [pace] から読み直す (← → は、動かした結果で文節を選ぶ状態に入ると遅くなる)。
 *
 * 時刻が来るたびに alive を確かめ、false なら動作を起こさずに自分で止まる（止める呼び出しが抜けても、押下より長くは続かない）。
 */
class KeyRepeater(
    private val schedule: (delayMs: Long, task: () -> Unit) -> Unit,
    private val cancel: () -> Unit,
) {
    private var generation = 0

    /** [firstMs]: 最初の1回から繰り返しが始まるまでの待ち。[repeatMs]: 繰り返しの間隔。 */
    data class Pace(val firstMs: Long, val repeatMs: Long)

    fun start(alive: () -> Boolean = { true }, pace: () -> Pace = { KEY }, action: () -> Unit) {
        stop()
        val gen = generation
        action()
        if (gen != generation) return   // 動作の中から止められた
        lateinit var tick: () -> Unit
        tick = {
            if (gen == generation) {
                if (alive()) {
                    action()
                    if (gen == generation) schedule(pace().repeatMs, tick)
                } else {
                    stop()
                }
            }
        }
        schedule(pace().firstMs, tick)
    }

    fun stop() {
        generation++
        cancel()
    }

    companion object {
        /** 削除キーとカーソル移動。Android の物理キーの繰り返しの既定 (ViewConfiguration の key repeat: 400 ms 後から 50 ms ごと) と同じ。 */
        val KEY = Pace(400L, 50L)

        /**
         * 文節を選ぶ・伸び縮みさせる間の ← → の繰り返しの間隔。1 段ごとに変換の結果と候補が変わるので、
         * 人が目で見て指を離すまでの時間 (視覚の単純な反応で約 250 ms) より長くし、見えた位置で離せば次の段へ進まないようにする。
         * 50 ms ごとでは、1.5 秒ほどで文の端まで進み、途中で止められなかった (エミュレーターで確認)。
         */
        const val CLAUSE_REPEAT_MS = 300L
    }
}
