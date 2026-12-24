package dev.uzumi.ime

import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import dev.uzumi.ime.clipboard.ClipboardHistoryCapturePolicy
import dev.uzumi.ime.clipboard.ClipboardHistoryIdentity
import dev.uzumi.ime.clipboard.ClipboardHistoryItem
import dev.uzumi.ime.clipboard.ClipboardHistoryRules
import dev.uzumi.ime.clipboard.ClipboardHistoryStore
import dev.uzumi.ime.clipboard.ClipboardHistoryStores
import dev.uzumi.ime.clipboard.RecentClipboard
import dev.uzumi.ime.clipboard.RecentClipboardRules
import dev.uzumi.ime.editor.EditorSession
import dev.uzumi.ime.editor.InputFieldPolicy
import dev.uzumi.ime.evaluation.EvaluationCounter
import dev.uzumi.ime.evaluation.OperationKind
import dev.uzumi.ime.keyboard.CandidateBarViews
import dev.uzumi.ime.keyboard.ClipboardHistoryPanel
import dev.uzumi.ime.keyboard.ToolbarPreferences

/**
 * IMEのクリップボード機能（コピーの監視、貼り付けの提案、履歴の一覧、期限切れの削除）をまとめて持つ。
 * 編集セッションと表示の状態は[UzumiInputMethodService]が持つため、使うたびに問い合わせる。
 * 履歴の項目は、並べたときの編集セッションの番号を操作時に照合し、入力欄が替わっていれば何もしない。
 * 提案は、作ったときの番号が今のセッションと同じ間だけ表示する。貼り付けは押した時点のセッションへ行い、
 * 有効な提案があればその本文、なければ現在のコピーを使う。
 *
 * @param context 設定・履歴・文字列の取得と、表示部品の作成に使うIMEのservice。接続前に渡されるため作成時には使わない
 * @param handler 期限のタイマーと、変更通知の処理を載せるUI threadのhandler
 * @param currentSession 今の編集セッション
 * @param currentPolicy 今の入力欄の制限。欄が不明ならnull
 * @param isInputViewVisible キーボードを表示中か
 * @param refreshCandidates 提案や履歴が変わった後に、候補バーと機能バーを作り直す
 * @param refreshEditPanelState 貼り付けの可否が変わった後に、編集パネルへ反映する
 * @param hideOtherOverlays 履歴を開く前に、キーボード面に重ねた他の一覧・パネルを閉じる
 * @param scheduleConversionTimeout 貼り付けで始まった変換の応答を待つ期限を設定する
 */
internal class ClipboardController(
    private val context: Context,
    private val handler: Handler,
    private val evaluation: EvaluationCounter,
    private val currentSession: () -> EditorSession?,
    private val currentPolicy: () -> InputFieldPolicy?,
    private val isInputViewVisible: () -> Boolean,
    private val refreshCandidates: () -> Unit,
    private val refreshEditPanelState: () -> Unit,
    private val hideOtherOverlays: () -> Unit,
    private val scheduleConversionTimeout: (EditorSession) -> Unit,
) {
    // クリップボード本文はRecentClipboardの一時候補にだけ保持し、ログや設定へ保存しない。
    private var recentClipboard: RecentClipboard? = null

    // 本文をIME表示中だけ取得し、他の設定・履歴とは分けたnoBackupFilesDirへ保存する。
    private val historyStore: ClipboardHistoryStore
        get() = ClipboardHistoryStores.get(context)
    private var historyPanel: ClipboardHistoryPanel? = null
    private var historyExpiry: Runnable? = null
    private var historySessionEpoch: Long? = null
    private var suggestion: RecentClipboard.Suggestion? = null
    private var suggestionExpiry: Runnable? = null
    private var suggestionSessionEpoch: Long? = null

    /** 入力Viewと一緒に作り直した履歴の面を使い始める。履歴は閉じた状態から始める。 */
    fun attachHistoryPanel(panel: ClipboardHistoryPanel) {
        historyPanel = panel
        historySessionEpoch = null
    }

    /** IME表示中だけクリップボード変更を監視し、貼り付け提案と履歴を更新する。 */
    fun startObservation() {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val observer = recentClipboard ?: RecentClipboard(manager, onClipboardChanged = {
            val identity = recentClipboard?.currentHistoryIdentity()
            val policyAtChange = capturePolicy()
            val historyEnabled = UzumiSettings.isClipboardHistoryEnabled(context)
            val visibleAtChange = isInputViewVisible()
            handler.post {
                // OFFの間も本文を読まずに処理済みとして記録し、ONへ戻した後に保存しないようにする。
                if (identity != null && visibleAtChange) {
                    captureHistory(identity, policyAtChange, historyEnabled)
                }
                if (isInputViewVisible()) refreshSuggestion()
            }
        }).also { recentClipboard = it }
        if (observer.startObserving()) {
            captureHistory()
            scheduleHistoryExpiry()
            refreshSuggestion()
        } else {
            suggestion = null
            suggestionSessionEpoch = null
            refreshCandidates()
            refreshEditPanelState()
        }
    }

    /** キーボード非表示時にclipboard監視と提案を止め、履歴期限timerは継続する。 */
    fun stopObservation() {
        recentClipboard?.close()
        clearSuggestion()
        hideHistory()
        refreshEditPanelState()
    }

    /** IMEの終了時に、監視に加えて履歴期限timerも止める。 */
    fun destroy() {
        stopObservation()
        historyExpiry?.let(handler::removeCallbacks)
        historyExpiry = null
    }

    /** 今、期限にかかわらず貼り付けられるテキストのコピーがあるか。本文は読まない。 */
    fun hasCurrentText(): Boolean = recentClipboard?.hasCurrentText() == true

    /** 表示中に作った候補だけを有効にし、60秒後に本文表示を含む一時状態を破棄する。 */
    fun refreshSuggestion() {
        if (!isInputViewVisible()) return
        suggestionExpiry?.let(handler::removeCallbacks)
        suggestionExpiry = null
        val observer = recentClipboard ?: return
        val latest = observer.currentSuggestion(sensitiveField = currentPolicy()?.isSensitive == true)
        suggestion = latest
        suggestionSessionEpoch = currentSession()?.sessionEpoch
        if (latest != null) {
            val expiry = Runnable {
                if (isInputViewVisible() && suggestion === latest &&
                    suggestionSessionEpoch == currentSession()?.sessionEpoch
                ) {
                    suggestion = null
                    suggestionSessionEpoch = null
                    suggestionExpiry = null
                    refreshCandidates()
                    refreshEditPanelState()
                }
            }
            suggestionExpiry = expiry
            handler.postDelayed(expiry, (latest.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L))
        }
        refreshCandidates()
        refreshEditPanelState()
    }

    /** 自動提案が[session]に対して有効かを返す。 */
    fun hasSuggestionFor(session: EditorSession?): Boolean =
        session != null && suggestion != null && suggestionSessionEpoch == session.sessionEpoch

    /** ✕で閉じた提案は同じclipでは再表示せず、通常の候補バーへ戻す。 */
    private fun dismissSuggestion() {
        suggestion?.let { recentClipboard?.dismiss(it) }
        clearSuggestion()
        refreshCandidates()
    }

    /** 表示中の提案と期限タイマーを捨てる。 */
    private fun clearSuggestion() {
        suggestionExpiry?.let(handler::removeCallbacks)
        suggestionExpiry = null
        suggestion = null
        suggestionSessionEpoch = null
    }

    /**
     * clipをIME本文としてそのまま貼り付ける。
     * 自動提案の表示中はラベルと同じ世代の本文だけを貼り、提案がない場合は期限にかかわらず現在の本文を貼る。
     */
    fun pasteCurrent() {
        val current = currentSession() ?: return
        if (!isInputViewVisible() || !current.isActive) return
        val observer = recentClipboard ?: return
        val shown = suggestion?.takeIf { hasSuggestionFor(current) }
        captureHistory()
        val text = if (shown != null) observer.readForPaste(shown) else observer.readCurrentForPaste()
        if (text == null) {
            refreshSuggestion()
            return
        }
        if (!isInputViewVisible() || currentSession() !== current || !current.isActive) return
        current.pasteText(text)
        shown?.let { observer.dismiss(it) }
        clearSuggestion()
        scheduleConversionTimeout(current)
        refreshCandidates()
    }

    /** clip通知時に観測したpolicyと識別情報を使い、機密本文や遅れて変わった欄の条件を持ち込まない。 */
    private fun captureHistory(
        observedIdentity: ClipboardHistoryIdentity? = null,
        policyAtChange: ClipboardHistoryCapturePolicy = capturePolicy(),
        historyEnabledAtChange: Boolean = UzumiSettings.isClipboardHistoryEnabled(context),
    ) {
        val observer = recentClipboard
        val identity = observedIdentity ?: observer?.currentHistoryIdentity() ?: return
        val store = historyStore
        if (store.wasHandled(identity)) return
        if (!historyEnabledAtChange || ClipboardHistoryRules.copiedBeforeEnabled(
                identity.timestamp,
                UzumiSettings.clipboardHistoryEnabledSinceMillis(context),
            )
        ) {
            store.markHandled(identity)
            return
        }

        val mayStoreText = ClipboardHistoryRules.mayStoreText(
            clipboardSensitive = identity.clipboardSensitive,
            capturePolicy = policyAtChange,
        )
        if (!mayStoreText || evaluation.isRecording || !UzumiSettings.isClipboardHistoryEnabled(context) ||
            !isInputViewVisible() || currentSession()?.isActive != true || observer == null
        ) {
            store.markHandled(identity)
        } else {
            val text = observer.readForHistory(identity, sensitiveField = policyAtChange.sensitiveField)
            if (text == null) store.markHandled(identity) else store.add(identity, text)
        }
        scheduleHistoryExpiry()
        if (historyPanel?.isShowing == true) refreshHistoryPanel()
    }

    /** clipboard listenerが届いた時点の欄・学習・評価状態を本文なしで記録する。 */
    private fun capturePolicy(): ClipboardHistoryCapturePolicy =
        ClipboardHistoryRules.capturePolicy(currentPolicy(), evaluation.isRecording)

    /** 履歴パネルを開ける表示状態、設定、入力欄、評価状態かを一か所で確認する。 */
    fun canShowHistory(): Boolean {
        val current = currentSession()
        return isInputViewVisible() && current?.isActive == true &&
            ClipboardHistoryRules.mayShowHistory(
                current.policy,
                historyEnabled = UzumiSettings.isClipboardHistoryEnabled(context),
                evaluationRecording = evaluation.isRecording,
            )
    }

    /** キーボード面へ履歴を重ね、候補一覧や機能一覧とは同時に表示しない。 */
    fun showHistory() {
        if (!canShowHistory()) return
        hideOtherOverlays()
        historySessionEpoch = currentSession()?.sessionEpoch
        refreshHistoryPanel()
    }

    /** 履歴の面を閉じ、開いたときの編集セッションとの結び付きを解く。 */
    fun hideHistory() {
        historyPanel?.hide()
        historySessionEpoch = null
    }

    /** 現在の履歴をパネルへ反映し、各ボタンを同じ編集セッションへ結び付ける。 */
    private fun refreshHistoryPanel() {
        val panel = historyPanel ?: return
        val current = currentSession()
        val epoch = historySessionEpoch
        if (!panel.isShowing && epoch == null) return
        if (!canShowHistory() || current == null || epoch != current.sessionEpoch) {
            hideHistory()
            return
        }
        panel.show(
            items = historyStore.readItems(),
            onPaste = { item -> pasteHistoryItem(item, current.sessionEpoch) },
            onPin = { item, pinned -> setHistoryPinned(item, pinned, current.sessionEpoch) },
            onDelete = { item -> deleteHistoryItem(item, current.sessionEpoch) },
            onClearAll = { confirmClearHistory(current.sessionEpoch) },
            onClose = ::hideHistory,
        )
        scheduleHistoryExpiry()
    }

    /** 期限切れでない同一履歴項目を、変換や学習を通さない既存の貼り付け経路へ渡す。 */
    private fun pasteHistoryItem(item: ClipboardHistoryItem, sessionEpoch: Long) {
        val current = currentSession() ?: return
        if (!canShowHistory() || current.sessionEpoch != sessionEpoch) return
        val stored = historyStore.readItems().firstOrNull {
            it.text == item.text && it.copiedAtMillis == item.copiedAtMillis
        } ?: return
        if (!current.pasteText(stored.text)) return
        hideHistory()
        scheduleConversionTimeout(current)
        refreshCandidates()
    }

    /** 選んだ履歴の固定状態を更新し、期限切れを含む最新一覧を再描画する。 */
    private fun setHistoryPinned(item: ClipboardHistoryItem, pinned: Boolean, sessionEpoch: Long) {
        if (!canShowHistory() || currentSession()?.sessionEpoch != sessionEpoch) return
        historyStore.setPinned(item.text, pinned)
        refreshHistoryPanel()
        refreshCandidates()
    }

    /** 選んだ履歴を削除し、現在clipの処理済み識別情報を維持する。 */
    private fun deleteHistoryItem(item: ClipboardHistoryItem, sessionEpoch: Long) {
        if (!canShowHistory() || currentSession()?.sessionEpoch != sessionEpoch) return
        historyStore.delete(item.text)
        refreshHistoryPanel()
        // 消した履歴を、最近コピーした文字の段からも消す。
        refreshCandidates()
    }

    /** 全削除前に確認し、同じ現在clipが次回表示時に再追加されないよう識別情報を残す。 */
    private fun confirmClearHistory(sessionEpoch: Long) {
        if (!canShowHistory() || currentSession()?.sessionEpoch != sessionEpoch) return
        historyPanel?.showClearConfirmation {
            if (canShowHistory() && currentSession()?.sessionEpoch == sessionEpoch) {
                historyStore.clearAll(recentClipboard?.currentHistoryIdentity())
                refreshHistoryPanel()
                scheduleHistoryExpiry()
                refreshCandidates()
            }
        }
    }

    /** 未固定履歴の最古期限に合わせ、IME非表示や設定OFFでもサービス中は自動削除を続ける。 */
    fun scheduleHistoryExpiry() {
        historyExpiry?.let(handler::removeCallbacks)
        historyExpiry = null
        val nextExpiry = historyStore.nextExpiryMillis() ?: return
        val expiry = Runnable {
            historyExpiry = null
            historyStore.readItems()
            if (historyPanel?.isShowing == true) {
                refreshHistoryPanel()
            }
            // 最近コピーした文字の段からも、期限の切れた履歴を消す。
            if (isInputViewVisible()) refreshCandidates()
            scheduleHistoryExpiry()
        }
        historyExpiry = expiry
        handler.postDelayed(expiry, (nextExpiry - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    /**
     * 最近コピーした文字を[rows]段に並べる。コピーして間もない文字（貼り付けの提案）を強調して先頭に置き、続けて履歴を新しい順に置く。
     * 押すとその文字を貼り付ける。履歴を出せない欄（パスワード欄など）では提案だけを出す。
     * [historyButton]は先頭の段の左端に置く、履歴の一覧を開くボタン。履歴を出せない欄では場所を残して隠す。
     */
    fun createRows(views: CandidateBarViews, current: EditorSession?, rows: Int, historyButton: View): View {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val shown = suggestion?.takeIf { hasSuggestionFor(current) }
        val historyShown = canShowHistory()
        val sessionEpoch = current?.sessionEpoch
        // 提案と同じコピーは履歴にも入っているため、コピーした時刻で見分けて二重に出さない。
        val history = if (historyShown && sessionEpoch != null) {
            historyStore.readItems().filter { it.copiedAtMillis != shown?.identity?.timestamp }
        } else {
            emptyList()
        }
        val chips = buildList<View> {
            if (shown != null) add(suggestionChip(views, shown))
            history.forEach { item ->
                val label = RecentClipboardRules.preview(item.text, RecentClipboardRules.DEFAULT_PREVIEW_CODE_POINTS) ?: return@forEach
                add(views.chip(label, context.getString(R.string.clipboard_row_item_description, label), false) {
                    evaluation.record(OperationKind.OTHER)
                    pasteHistoryItem(item, sessionEpoch!!)
                }.apply { limitChipWidth(this) })
            }
        }
        val emptyHint = when {
            chips.isNotEmpty() -> null
            historyShown -> context.getString(R.string.clipboard_row_empty)
            !UzumiSettings.isClipboardHistoryEnabled(context) -> context.getString(R.string.clipboard_row_history_off)
            else -> null
        }
        val lines = ToolbarPreferences.splitAcrossRows(chips, rows).ifEmpty { listOf(emptyList()) }
        repeat(rows) { rowIndex ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (rowIndex == 0) {
                if (!historyShown) historyButton.visibility = View.INVISIBLE
                line.addView(historyButton)
                emptyHint?.let { line.addView(views.hint(it)) }
            }
            lines.getOrNull(rowIndex).orEmpty().forEach(line::addView)
            column.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(line, FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        return column
    }

    /** 待機中のクリップボード提案を予測候補より左（[index]の位置）へ置き、本文貼付と提案解除を別々に押せるようにする。 */
    fun addSuggestion(views: CandidateBarViews, current: EditorSession?, leading: LinearLayout, index: Int = leading.childCount) {
        val shown = suggestion?.takeIf { hasSuggestionFor(current) } ?: return
        leading.addView(suggestionChip(views, shown), index)
        leading.addView(views.iconButton(R.drawable.ic_close, context.getString(R.string.clipboard_suggestion_dismiss)) {
            dismissSuggestion()
        }, index + 1)
    }

    /** 押すと提案中のコピーを貼り付ける札を作る。 */
    private fun suggestionChip(views: CandidateBarViews, shown: RecentClipboard.Suggestion): View =
        views.chip(context.getString(R.string.clipboard_suggestion_label, shown.label),
            context.getString(R.string.clipboard_suggestion_description), true) {
            evaluation.record(OperationKind.OTHER)
            pasteCurrent()
        }.apply { limitChipWidth(this) }

    /** 長いコピーでもInline候補やほかの札の幅を残すよう、札の幅を画面幅の半分までに抑えて末尾を省略する。 */
    private fun limitChipWidth(chip: TextView) {
        chip.maxLines = 1
        chip.ellipsize = TextUtils.TruncateAt.END
        chip.maxWidth = context.resources.displayMetrics.widthPixels / 2
    }
}
