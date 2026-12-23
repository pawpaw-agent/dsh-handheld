package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * ask_user_question 历史卡片的纯解析（对齐 Web AskQuestionCard 已回答展示）：
 * - args.questions = [{id, question, ...}]，id 不能重复，question 必填；空列表/非法结构返回 null。
 * - 结果 JSON = {answers:[{id, selected:[string], custom?:string}]}；selected 必须是字符串数组。
 * - 已回答数量 = selected 非空或 custom 非空的答案数。
 */
internal data class AskQuestionToolOption(val label: String, val description: String = "")

internal data class AskQuestionToolQuestion(
    val id: String,
    val question: String,
    val header: String = "",
    val detail: String = "",
    val multiSelect: Boolean = false,
    val options: List<AskQuestionToolOption> = emptyList(),
)

internal data class AskQuestionToolAnswer(val id: String, val selected: List<String>, val custom: String)

internal fun parseAskQuestionArgs(argsJson: String): List<AskQuestionToolQuestion>? {
    val root = runCatching { JSONObject(argsJson) }.getOrNull() ?: return null
    val array = root.optJSONArray("questions") ?: return null
    if (array.length() == 0) return null
    val ids = HashSet<String>()
    val out = ArrayList<AskQuestionToolQuestion>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: return null
        if (!item.has("id") || !item.has("question")) return null
        val id = item.optString("id")
        val question = item.optString("question")
        if (id.isBlank() || !ids.add(id)) return null
        val header = item.optString("header").trim()
        val detail = item.optString("detail").trim()
        val multiSelect = item.optBoolean("multiSelect", false)
        val options = ArrayList<AskQuestionToolOption>()
        item.optJSONArray("options")?.let { array ->
            for (j in 0 until array.length()) {
                val option = array.optJSONObject(j) ?: continue
                val label = option.optString("label").trim()
                if (label.isEmpty()) continue
                options += AskQuestionToolOption(label, option.optString("description").trim())
            }
        }
        out += AskQuestionToolQuestion(id, question, header, detail, multiSelect, options)
    }
    return out
}

internal fun parseAskQuestionAnswers(result: String): List<AskQuestionToolAnswer>? {
    val root = runCatching { JSONObject(result.trim()) }.getOrNull() ?: return null
    val array = root.optJSONArray("answers") ?: return null
    return parseAskQuestionAnswerArray(array)
}

private fun parseAskQuestionAnswerArray(array: JSONArray): List<AskQuestionToolAnswer>? {
    val out = ArrayList<AskQuestionToolAnswer>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: return null
        if (!item.has("id") || !item.has("selected")) return null
        val selectedArray = item.optJSONArray("selected") ?: return null
        val selected = ArrayList<String>()
        for (j in 0 until selectedArray.length()) {
            val value = selectedArray.opt(j) as? String ?: return null
            selected += value
        }
        val custom = when (val raw = item.opt("custom")) {
            null, JSONObject.NULL -> ""
            is String -> raw
            else -> return null
        }
        out += AskQuestionToolAnswer(item.optString("id"), selected, custom)
    }
    return out
}

/** 与 args.questions 按 id 配对；数量或 id 不一致时返回 null（Web pairAnswers 同样拒绝错配）。 */
internal fun pairAskQuestionAnswers(
    questions: List<AskQuestionToolQuestion>,
    answers: List<AskQuestionToolAnswer>,
): Map<String, List<String>>? {
    if (questions.size != answers.size) return null
    val byId = HashMap<String, AskQuestionToolAnswer>()
    for (answer in answers) {
        if (byId.put(answer.id, answer) != null) return null
    }
    val out = LinkedHashMap<String, List<String>>()
    for (question in questions) {
        val answer = byId[question.id] ?: return null
        val lines = ArrayList<String>()
        lines.addAll(answer.selected)
        if (answer.custom.isNotBlank()) lines += answer.custom
        out[question.id] = lines
    }
    return out
}

/** 提问被取消/中断时的历史行提示（对齐 Web ask.cancelled / ask.interrupted）。 */
internal data class AskQuestionErrorState(val summary: String, val detail: String)

internal fun askQuestionErrorState(code: String?): AskQuestionErrorState? = when (code?.trim()) {
    "ASK_CANCELLED" -> AskQuestionErrorState("已取消", "本轮已取消，未提交回答")
    "ASK_ABORTED" -> AskQuestionErrorState("已中断", "本轮已中断，未提交回答")
    else -> null
}

internal fun askQuestionAnsweredCount(answers: List<AskQuestionToolAnswer>): Int =
    answers.count { it.selected.isNotEmpty() || it.custom.isNotBlank() }

internal fun askQuestionSummary(questions: List<AskQuestionToolQuestion>, answers: List<AskQuestionToolAnswer>?): String {
    if (answers != null) return "已回答 " + askQuestionAnsweredCount(answers) + "/" + answers.size
    return questions.firstOrNull()?.question?.trim().orEmpty().let { if (it.isBlank()) "提问" else it.take(80) }
}
/** `userQuestions` 投影（仅含可回答 active 与已结算 settled 两部分；wire 可能包在 questions 下）。 */
internal data class UserQuestionsProjection(
    val available: Boolean = false,
    val activeCallIds: Set<String> = emptySet(),
    val settledAnswers: Map<String, List<AskQuestionToolAnswer>> = emptyMap(),
)

/** 严格解析 userQuestions 投影；结构非法返回 null（调用方按 available=false 回退旧行为）。 */
internal fun parseUserQuestionsProjection(value: JSONObject?): UserQuestionsProjection? {
    if (value == null) return null
    val root = value.optJSONObject("questions") ?: value
    val activeArray = root.optJSONArray("active") ?: return null
    val settledArray = root.optJSONArray("settled") ?: return null
    val active = HashSet<String>()
    for (i in 0 until activeArray.length()) {
        val item = activeArray.optJSONObject(i) ?: return null
        val callId = item.opt("callId") as? String ?: return null
        if (callId.isBlank()) return null
        active += callId
    }
    val settled = LinkedHashMap<String, List<AskQuestionToolAnswer>>()
    for (i in 0 until settledArray.length()) {
        val item = settledArray.optJSONObject(i) ?: return null
        val callId = item.opt("callId") as? String ?: return null
        if (callId.isBlank()) return null
        val answersArray = item.optJSONArray("answers") ?: return null
        val answers = parseAskQuestionAnswerArray(answersArray) ?: return null
        settled[callId] = answers
    }
    return UserQuestionsProjection(available = true, activeCallIds = active, settledAnswers = settled)
}

/** 严格检查 ask 结果的 pending 信封：{pending:true, callId:"..."}（Web isPendingResult）。 */
internal fun isAskQuestionPendingResult(result: String): Boolean {
    val root = runCatching { JSONObject(result.trim()) }.getOrNull() ?: return false
    if (!root.optBoolean("pending", false)) return false
    return root.optString("callId").isNotBlank()
}

internal data class AskQuestionCardState(
    val header: String,
    val detail: String = "",
    val answers: List<AskQuestionToolAnswer>? = null,
    val closed: Boolean = false,
)

/**
 * 对齐 Web AskQuestionRow 的展示状态：
 * 1) ASK_CANCELLED/ABORTED 错误态优先；
 * 2) active（仍可答题）→ 已继续工作，仍可回答 + pendingDetail；
 * 3) settled 空批次 → 已结束 + closedDetail（问题列表仍显示为未回答）；
 * 4) 直接结果或 settled 有答案 → 已回答 x/y；
 * 5) pending 信封：投影不可用（旧快照）回退「等待回答」，投影可用但无 active/settled → 已结束；
 * 6) 其余默认按问题首项摘要。
 */
internal fun resolveAskQuestionCardState(
    questions: List<AskQuestionToolQuestion>,
    result: String,
    isError: Boolean,
    errorState: AskQuestionErrorState?,
    active: Boolean,
    settledAnswers: List<AskQuestionToolAnswer>?,
    projectionAvailable: Boolean,
): AskQuestionCardState {
    val directAnswers = if (!isError) parseAskQuestionAnswers(result) else null
    if (errorState != null) {
        return AskQuestionCardState(header = errorState.summary, detail = errorState.detail, answers = directAnswers ?: settledAnswers)
    }
    if (isError) {
        return AskQuestionCardState(header = "提问失败", answers = settledAnswers)
    }
    val effective = directAnswers ?: settledAnswers
    if (active) {
        return AskQuestionCardState(
            header = "已继续工作，仍可回答",
            detail = "等待中的问题仍可在输入框中回答",
            answers = effective,
        )
    }
    if (settledAnswers != null && settledAnswers.isEmpty()) {
        return AskQuestionCardState(
            header = "已结束",
            detail = "该问题已结束，结果见下方对话",
            closed = true,
        )
    }
    if (effective != null) {
        return AskQuestionCardState(header = askQuestionSummary(questions, effective), answers = effective)
    }
    val pending = isAskQuestionPendingResult(result) || runCatching {
        JSONObject(result.trim()).optBoolean("pending", false)
    }.getOrDefault(false)
    if (pending) {
        if (!projectionAvailable) return AskQuestionCardState(header = "等待回答")
        return AskQuestionCardState(
            header = "已结束",
            detail = "该问题已结束，结果见下方对话",
            closed = true,
        )
    }
    return AskQuestionCardState(header = askQuestionSummary(questions, null))
}