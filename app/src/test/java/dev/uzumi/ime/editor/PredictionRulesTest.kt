package dev.uzumi.ime.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/** 通常の候補と予測を一つの列へ並べる規則を検証する。 */
class PredictionRulesTest {
    /** 通常の候補の上位3件を左端に保ち、上位の予測をその直後、残りの予測を最後に置く。 */
    @Test
    fun ordersPredictionsAroundRegularCandidates() {
        assertEquals(
            listOf("通常1", "通常2", "通常3", "上位1", "上位2", "通常4", "通常5", "後ろ1"),
            PredictionRules.orderCandidates(
                regular = listOf("通常1", "通常2", "通常3", "通常4", "通常5"),
                early = listOf("上位1", "上位2"),
                late = listOf("後ろ1"),
            ),
        )
    }

    /** 通常の候補が3件に満たなければ、その直後に予測を続ける。 */
    @Test
    fun placesPredictionsRightAfterFewRegularCandidates() {
        assertEquals(
            listOf("通常1", "上位1", "後ろ1"),
            PredictionRules.orderCandidates(listOf("通常1"), early = listOf("上位1"), late = listOf("後ろ1")),
        )
    }

    /** 片方しか候補が無いときは、その並びを変えない。 */
    @Test
    fun keepsOrderWhenOnlyOneKindExists() {
        val regular = listOf("通常1", "通常2", "通常3", "通常4")
        assertEquals(regular, PredictionRules.orderCandidates(regular, early = emptyList(), late = emptyList()))
        assertEquals(
            listOf("上位1", "後ろ1"),
            PredictionRules.orderCandidates(emptyList(), early = listOf("上位1"), late = listOf("後ろ1")),
        )
    }
}
