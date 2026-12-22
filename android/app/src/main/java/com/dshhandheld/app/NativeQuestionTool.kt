package com.dshhandheld.app

import org.json.JSONObject

/**
 * ask_user_question 历史卡片的纯解析（对齐 Web AskQuestionCard 已回答展示）：
 * - args.questions = [{id, question, ...}]，id 不能重复，question 必填；空列表/非法结构返回 null。
 * - 结果 JSON = {answers:[{id, selected:[string], custom?:string}]}；selected 必须是字符串数组。
 * - 已回答数量 = selected 非空或 custom 非空的答案数。
 */
internal data class AskQuestionToolQuestion(val id: String, val question: String)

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
        out += AskQuestionToolQuestion(id, question)
    }
    return out
}

internal fun parseAskQuestionAnswers(result: String): List<AskQuestionToolAnswer>? {
    val root = runCatching { JSONObject(result.trim()) }.getOrNull() ?: return null
    val array = root.optJSONArray("answers") ?: return null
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
