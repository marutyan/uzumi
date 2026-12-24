package dev.uzumi.ime.editor

/**
 * Editorの選択範囲の予想と、遅れて届く選択通知を照合するための記録を持つ。
 * 自分の書込みの通知と、外部のカーソル移動を見分けるために[EditorSession]が使う。Editorの読み書きはしない。
 */
internal class EditorSelectionTracker(initialAnchor: Int, initialFocus: Int) {
    /** 範囲選択の固定端。[focus]と必ず一組で既知または不明（null）になる。 */
    var anchor: Int? = null
        private set

    /** 範囲選択の移動端。 */
    var focus: Int? = null
        private set

    /** 選択範囲の向きによらない開始位置。不明ならnull。 */
    val start: Int?
        get() = anchor?.let { a -> focus?.let { f -> minOf(a, f) } }

    /** 選択範囲の向きによらない終了位置。不明ならnull。 */
    val end: Int?
        get() = anchor?.let { a -> focus?.let { f -> maxOf(a, f) } }

    /** 文字範囲を選択していると分かっているか。選択範囲が不明ならfalse。 */
    val hasRange: Boolean
        get() = start != end

    /** 最後に送ったcompositionについて、Editorから届くはずの範囲とカーソル。 */
    var expectedComposition: CompositionGeometry? = null
        private set

    // 前に送ったcomposition。まだ届いていない通知を、外部の変更と取り違えないために残す。
    private val staleCompositions = mutableListOf<CompositionGeometry>()

    // 確定操作の遅延通知を、後から始まったcompositionと区別するために保持する。
    private val committedSelections = mutableListOf<SelectionTransition>()

    init {
        set(initialAnchor, initialFocus)
    }

    /** 選択範囲の予想を向きごと更新する。どちらかが不明（nullか負）なら、0とみなさず全体を不明にする。 */
    fun set(anchor: Int?, focus: Int?) {
        val known = anchor != null && focus != null && anchor >= 0 && focus >= 0
        this.anchor = anchor.takeIf { known }
        this.focus = focus.takeIf { known }
    }

    /** 今送ったcompositionを期待値にし、それまでの期待値は遅延通知の照合用に残す。 */
    fun recordExpectedComposition(geometry: CompositionGeometry) {
        expectedComposition?.takeIf { it != geometry }?.let(::rememberStaleComposition)
        expectedComposition = geometry
    }

    /** 期待どおりの通知が届いたcompositionを、確かめた位置[geometry]で持ち直し、それより前の記録を捨てる。 */
    fun confirmExpectedComposition(geometry: CompositionGeometry) {
        expectedComposition = geometry
        staleCompositions.clear()
    }

    /** compositionを消した後も、先に送った選択通知を遅延判定できるよう残す。 */
    fun rememberStaleComposition(geometry: CompositionGeometry) {
        staleCompositions += geometry
        while (staleCompositions.size > MAX_PENDING_NOTIFICATIONS) staleCompositions.removeAt(0)
    }

    /** 以前のcompositionへの遅延通知なら、その記録を一つ消してtrueを返す。 */
    fun consumeStaleComposition(candidatesStart: Int, candidatesEnd: Int, cursor: Int): Boolean {
        val index = staleCompositions.indexOfFirst { it.matches(candidatesStart, candidatesEnd, cursor) }
        if (index < 0) return false
        staleCompositions.removeAt(index)
        return true
    }

    /** compositionの期待値と、遅延通知の照合用の記録を捨てる。 */
    fun clearCompositions() {
        expectedComposition = null
        staleCompositions.clear()
    }

    /** compositionと確定操作の両方について、通知の照合用の記録をすべて捨てる。選択範囲の予想は残す。 */
    fun clearExpectations() {
        clearCompositions()
        committedSelections.clear()
    }

    /** 確定や削除の後にEditorから届くはずの選択範囲の移動を、送った順に残す。 */
    fun recordCommitted(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int) {
        committedSelections += SelectionTransition(oldStart, oldEnd, newStart, newEnd)
        while (committedSelections.size > MAX_PENDING_NOTIFICATIONS) committedSelections.removeAt(0)
    }

    /** 遅延した確定通知なら、連続する自己遷移をまとめて消費してtrueを返す。Editorが複数の操作を一つの通知にまとめて送る場合に対応する。 */
    fun consumeCommitted(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int): Boolean {
        for (endIndex in committedSelections.indices) {
            if (!committedSelections[endIndex].endsAt(newStart, newEnd)) continue
            for (startIndex in 0..endIndex) {
                if (!committedSelections[startIndex].startsAt(oldStart, oldEnd)) continue
                val isContinuous = (startIndex until endIndex).all { index ->
                    val next = committedSelections[index + 1]
                    committedSelections[index].endsAt(next.oldStart, next.oldEnd)
                }
                if (!isContinuous) continue
                repeat(endIndex + 1) { committedSelections.removeAt(0) }
                return true
            }
        }
        return false
    }

    private companion object {
        /**
         * 遅延通知の照合に残す記録の上限。ライブ変換では一打鍵で読みの表示と変換結果の表示の
         * 2回（カーソルが末尾以外なら位置の指定を加えて最大4回）書き込むため、明示変換で使っていた8では
         * 2〜4打鍵分の遅れしか照合できない。照合できない遅延通知は外部の変更とみなしてcompositionを
         * 確定・破棄するので、速い連続入力でも誤って確定しないよう32（8打鍵以上）にする。
         */
        const val MAX_PENDING_NOTIFICATIONS = 32
    }
}

/** 確定操作の前後で期待するselection範囲を表す。 */
private data class SelectionTransition(
    val oldStart: Int,
    val oldEnd: Int,
    val newStart: Int,
    val newEnd: Int,
) {
    /** Editorのselectionがこの遷移の開始範囲と一致するかを返す。 */
    fun startsAt(start: Int, end: Int): Boolean {
        if (oldStart < 0 || oldEnd < 0 || start < 0 || end < 0) return false
        return oldStart == minOf(start, end) && oldEnd == maxOf(start, end)
    }

    /** Editorのselectionがこの遷移の終了範囲と一致するかを返す。 */
    fun endsAt(start: Int, end: Int): Boolean {
        if (newStart < 0 || newEnd < 0 || start < 0 || end < 0) return false
        return newStart == minOf(start, end) && newEnd == maxOf(start, end)
    }
}

/** Editorへ送ったcompositionの範囲長と期待cursorを表す。選択通知の照合と、削除を戻せる位置の確認に使う。 */
internal data class CompositionGeometry(
    val start: Int?,
    val displayLength: Int,
    val cursorOffset: Int,
) {
    /** composing spanとcursorがこの期待値に一致するかを返す。 */
    fun matches(candidatesStart: Int, candidatesEnd: Int, cursor: Int): Boolean {
        return matchesSpan(candidatesStart, candidatesEnd) &&
            cursor == candidatesStart + cursorOffset
    }

    /** cursorを除くcomposing spanがこの期待値に一致するかを返す。 */
    fun matchesSpan(candidatesStart: Int, candidatesEnd: Int): Boolean {
        return candidatesEnd - candidatesStart == displayLength &&
            (start == null || start == candidatesStart)
    }
}
