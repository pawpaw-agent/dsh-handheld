package com.dshhandheld.app

import android.content.SharedPreferences
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import com.dshhandheld.diag.DiagLog

/**
 * WebView 显示缩放：字号缩放（textZoom）与可选的「连布局一起缩放」（视图级缩放）。
 *
 * 视图级缩放先把 WebView 布局放大到 1/scale（CSS 视口随之变宽），再整体缩到 scale；
 * 不用 WebView 自己的缩放 API（对自带 viewport 的页面无效，page scale 还会把缩小钳制在 1.0）。
 * 只缩放 WebView 自己，错误页/诊断页等 root 的其它子 view 保持原尺寸。
 */
object WebZoom {
    /** 显示缩放百分比（100 = 原样；prefs，默认 85）。 */
    const val PREF_WEB_ZOOM = "web_zoom_pct"
    const val DEFAULT_WEB_ZOOM_PCT = 85
    /** 是否连布局一起缩放（默认关；关的时候只由 textZoom 缩字号）。 */
    const val PREF_WEB_ZOOM_LAYOUT = "web_zoom_layout"
    private const val TAG = "DshHandheld"

    fun pct(prefs: SharedPreferences): Int =
        prefs.getInt(PREF_WEB_ZOOM, DEFAULT_WEB_ZOOM_PCT).coerceIn(50, 200)

    fun scale(prefs: SharedPreferences): Float = pct(prefs) / 100f

    fun layoutEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(PREF_WEB_ZOOM_LAYOUT, false)

    /** 应用字号缩放；布局缩放开启时把字号倍率放回 100，避免双重缩小。 */
    fun applyTextZoom(wv: WebView?, prefs: SharedPreferences) {
        wv ?: return
        val value = if (layoutEnabled(prefs)) 100 else pct(prefs)
        if (wv.settings.textZoom != value) {
            wv.settings.textZoom = value
            DiagLog.i(TAG, "textZoom: ${value}%")
        }
    }

    /** 应用视图级缩放；scale >= 0.999 时显式复原。 */
    fun applyScale(wv: WebView?, prefs: SharedPreferences) {
        wv ?: return
        val host = wv.parent as? ViewGroup ?: return
        val value = if (layoutEnabled(prefs)) scale(prefs) else 1f
        if (value >= 0.999f) {
            if (wv.scaleX != 1f || wv.scaleY != 1f) {
                wv.scaleX = 1f
                wv.scaleY = 1f
                wv.pivotX = 0f
                wv.pivotY = 0f
                wv.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                DiagLog.i(TAG, "webScale: 复原为 100%")
            }
            return
        }
        val rw = host.width
        val rh = host.height
        if (rw <= 0 || rh <= 0) return
        val targetW = Math.ceil(rw / value.toDouble()).toInt()
        val targetH = Math.ceil(rh / value.toDouble()).toInt()
        val cur = wv.layoutParams
        if (cur.width == targetW && cur.height == targetH) return
        wv.layoutParams = FrameLayout.LayoutParams(targetW, targetH).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        wv.pivotX = 0f
        wv.pivotY = 0f
        wv.scaleX = value
        wv.scaleY = value
        DiagLog.i(TAG, "webScale: ${(value * 100).toInt()}%" +
            "（布局 ${rw}x${rh} → ${targetW}x${targetH}，CSS 视口约 ${Math.round(rw / value)}）")
    }
}
