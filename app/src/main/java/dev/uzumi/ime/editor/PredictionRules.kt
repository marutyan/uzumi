package dev.uzumi.ime.editor

import dev.uzumi.ime.conversion.PredictionCandidate
import dev.uzumi.ime.conversion.PredictionRequest
import dev.uzumi.ime.conversion.PredictionResult

/** 予測の表示順。earlyは通常の候補の上位の直後、lateは通常の候補の後ろに、[PredictionRules.orderCandidates]で並べる。 */
data class PredictionLayout(
    val result: PredictionResult,
    val early: List<PredictionCandidate>,
    val late: List<PredictionCandidate>,
)

/** 予測の並び順と、読みの一部だけを変換する予測の扱いを、編集セッションの状態を使わずに決める規則。 */
internal object PredictionRules {
    /** 予測より前に置く通常の候補の数。入力中の読みの本来の変換を左端に保つ。 */
    private const val MAX_REGULAR_BEFORE_PREDICTIONS = 3

    /** 通常の候補の上位に混ぜる予測の数。 */
    private const val MAX_EARLY_PREDICTIONS = 2

    /**
     * 予測を、通常の候補の上位に混ぜるものと、通常の候補の後ろに置くものに分ける。上位に混ぜるのは、打った読みで
     * そのまま始まる予測（読み全体の変換か続きを含む語）の最大2件だけにする。読みの先頭だけを変換する候補
     * （partialKeyあり）、表記ゆれでだけ一致する語（しょうかい→場外）、残りの予測は後ろへ回す。予測を前に並べすぎると、
     * 入力中の読みの本来の変換が候補バーの外へ押し出されるため。limitがあれば合計をその件数までにし、
     * 英語表記が入らないときは最初の英語候補を最後に置く（英語候補はMozc予測の後ろに並ぶため）。
     */
    fun layout(result: PredictionResult, limit: Int?): PredictionLayout {
        val typed = result.request.reading
        val early = result.candidates
            .filter { it.partialKey == null && !it.englishVariant && (it.reading ?: typed).startsWith(typed) }
            .take(MAX_EARLY_PREDICTIONS)
        val rest = result.candidates.filterNot { it in early }
        val late = if (limit == null) {
            rest
        } else {
            val shown = rest.take((limit - early.size).coerceAtLeast(0))
            val english = rest.firstOrNull(PredictionCandidate::englishVariant)
            if (english == null || english in shown || shown.isEmpty()) shown else shown.dropLast(1) + english
        }
        return PredictionLayout(result, early, late)
    }

    /**
     * 通常の候補の上位3件、[early]、残りの通常の候補、[late]の順に並べる。候補バーと候補一覧の並びを同じ規則にする。
     * 通常の候補が無いとき（次の語の予測）は予測だけが並ぶ。
     */
    fun <T> orderCandidates(regular: List<T>, early: List<T>, late: List<T>): List<T> =
        regular.take(MAX_REGULAR_BEFORE_PREDICTIONS) + early + regular.drop(MAX_REGULAR_BEFORE_PREDICTIONS) + late

    /** CandidateWindowのkeyが入力より短く、残りの読みをMozcの確定応答で確かめる必要がある候補かを返す。 */
    fun isPotentialPartial(request: PredictionRequest, candidate: PredictionCandidate): Boolean {
        val key = candidate.partialKey ?: return false
        if (request.isZeroQuery || candidate.id == null || candidate.englishVariant) return false
        val comparable: (String) -> String = if (request.kanaModifierInsensitive) {
            { value -> KanaModifier.stripModifiers(value) }
        } else {
            { value -> value }
        }
        val typed = comparable(request.reading)
        val candidateKey = comparable(key)
        return candidateKey.isNotEmpty() && typed.startsWith(candidateKey) && typed.length > candidateKey.length
    }

    /** 確定後にMozcのpreeditに残った読みを、必要なら12キーの入力表記へ対応づけて返す。打った読みと合わなければnull。 */
    fun typedRemainingReading(request: PredictionRequest, remaining: String): String? {
        if (request.reading.endsWith(remaining)) return remaining
        if (!request.kanaModifierInsensitive) return null
        val clusters = GraphemeClusters.split(remaining).size
        if (clusters == 0) return null
        val typed = GraphemeClusters.split(request.reading).takeLast(clusters).joinToString("")
        return typed.takeIf { KanaModifier.stripModifiers(it) == KanaModifier.stripModifiers(remaining) }
    }
}
