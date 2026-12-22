package com.dshhandheld.app

import android.app.Activity
import android.content.Context
import android.content.Intent

/** 计划全屏预览的 Markdown 文本分享 Intent：纯文本 + 标题作为主题；空标题回退「计划」。 */
internal fun planShareIntent(title: String, plan: String): Intent =
    Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "计划" })
        putExtra(Intent.EXTRA_TEXT, plan)
    }

/** 调起系统分享选择器；没有可用目标/启动失败返回 false。 */
internal fun sharePlanText(context: Context, title: String, plan: String): Boolean = runCatching {
    val chooser = Intent.createChooser(planShareIntent(title, plan), "分享计划")
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
    true
}.getOrDefault(false)
