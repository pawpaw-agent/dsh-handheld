package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Excel 工作簿只读预览（对齐 Web 表格预览的移动端版本）：
 * 多工作表 tab、列头纵向固定（横向随整表滚动）、横向/纵向滚动、数字右对齐、错误值着色；
 * 单元格最多两行截断显示，点按单元格查看完整文本并可复制。
 */
@Composable
internal fun SpreadsheetPreviewBody(
    workbook: SpreadsheetWorkbook,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val sheetNames = remember(workbook) { workbook.sheets.map { it.name } }
    var sheetIndex by remember(sheetNames) { mutableIntStateOf(0) }
    val safeIndex = sheetIndex.coerceIn(0, (workbook.sheets.size - 1).coerceAtLeast(0))
    val sheet = workbook.sheets.getOrNull(safeIndex)
    Column(modifier.fillMaxSize().background(p.bgBase).testTag("native-spreadsheet")) {
        if (workbook.sheets.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                workbook.sheets.forEachIndexed { index, item ->
                    val active = index == safeIndex
                    Box(
                        modifier = Modifier.padding(end = 6.dp).height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) p.primaryButton else p.bgSidebar)
                            .border(0.5.dp, if (active) p.primaryButton else p.borderL2, RoundedCornerShape(10.dp))
                            .clickable { sheetIndex = index }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.name,
                            color = if (active) p.primaryButtonText else p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.borderL2))
        }
        if (workbook.truncated) {
            Text(
                text = "表格内容过多，只显示部分单元格。",
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (sheet == null || sheet.rowCount == 0 || sheet.columnCount == 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("空工作表", color = p.textTertiary, fontSize = 13.sp)
            }
        } else {
            key(safeIndex) {
                SpreadsheetTable(sheet, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun SpreadsheetTable(sheet: SpreadsheetSheet, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    val cols = sheet.columnCount
    val rowHeaderWidth = 42.dp
    val cellWidth = 112.dp
    val headerHeight = 30.dp
    val rowHeight = 42.dp
    val totalWidth = rowHeaderWidth + cellWidth * cols
    val horizontal = rememberScrollState()
    var selectedCell by remember(sheet) { mutableStateOf<Pair<Int, Int>?>(null) }
    val context = LocalContext.current

    Box(modifier.fillMaxSize().horizontalScroll(horizontal)) {
        Column(Modifier.width(totalWidth).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(headerHeight).background(p.bgSidebar)) {
                Box(
                    modifier = Modifier.width(rowHeaderWidth).fillMaxHeight().border(0.5.dp, p.borderL1),
                    contentAlignment = Alignment.Center,
                ) {}
                for (col in 0 until cols) {
                    Box(
                        modifier = Modifier.width(cellWidth).fillMaxHeight().border(0.5.dp, p.borderL1)
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = spreadsheetColumnLabel(col),
                            color = p.textTertiary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("native-spreadsheet-grid"),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(sheet.rows) { rowIndex, row ->
                    Row(Modifier.fillMaxWidth().height(rowHeight)) {
                        Box(
                            modifier = Modifier.width(rowHeaderWidth).fillMaxHeight().background(p.bgSidebar)
                                .border(0.5.dp, p.borderL1),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (rowIndex + 1).toString(),
                                color = p.textTertiary,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                        for (col in 0 until cols) {
                            val cell = row.getOrNull(col)
                            val text = cell?.text.orEmpty()
                            val numeric = cell?.numeric == true
                            val error = cell?.error == true
                            Box(
                                modifier = Modifier.width(cellWidth).fillMaxHeight()
                                    .background(if (rowIndex % 2 == 1) p.bgBase else p.bgBase.copy(alpha = 0.6f))
                                    .border(0.5.dp, p.borderL1)
                                    .clickable(enabled = text.isNotEmpty()) { selectedCell = rowIndex to col }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
                            ) {
                                if (text.isNotEmpty()) {
                                    Text(
                                        text = text,
                                        color = if (error) p.error else p.textPrimary,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        fontWeight = if (cell?.bold == true) FontWeight.SemiBold else FontWeight.Normal,
                                        textAlign = if (numeric) TextAlign.End else TextAlign.Start,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selectedCell?.let { (rowIndex, colIndex) ->
        val cell = sheet.rows.getOrNull(rowIndex)?.getOrNull(colIndex)
        SpreadsheetCellDialog(
            reference = spreadsheetColumnLabel(colIndex) + (rowIndex + 1),
            cell = cell ?: SpreadsheetCell(""),
            onCopy = { value ->
                runCatching {
                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    manager?.setPrimaryClip(ClipData.newPlainText("单元格 " + spreadsheetColumnLabel(colIndex) + (rowIndex + 1), value))
                }
                selectedCell = null
            },
            onDismiss = { selectedCell = null },
        )
    }
}

@Composable
private fun SpreadsheetCellDialog(
    reference: String,
    cell: SpreadsheetCell,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.layer2)
                .border(0.5.dp, p.borderL2, RoundedCornerShape(20.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(reference, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (cell.numeric) {
                    Spacer(Modifier.width(8.dp))
                    Text("数值", color = p.textTertiary, fontSize = 11.sp)
                }
                if (cell.error) {
                    Spacer(Modifier.width(8.dp))
                    Text("错误值", color = p.error, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp, max = 240.dp).verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(10.dp)).background(p.bgBase)
                        .border(1.dp, p.borderL3, RoundedCornerShape(10.dp)).padding(10.dp),
                ) {
                    Text(
                        text = cell.text.ifEmpty { "（空单元格）" },
                        color = if (cell.error) p.error else if (cell.text.isEmpty()) p.textTertiary else p.textPrimary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        softWrap = true,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                MobButton(
                    text = "复制内容",
                    onClick = { onCopy(cell.text) },
                    enabled = cell.text.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
                MobButton(
                    text = "关闭",
                    onClick = onDismiss,
                    primary = false,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
