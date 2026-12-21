package com.dshhandheld.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    val rows = sheet.rowCount
    val cols = sheet.columnCount
    val rowHeaderWidth = 42.dp
    val defaultWidthChars = 14f
    val colWidths = (0 until cols).map { col ->
        val chars = sheet.columnWidths.getOrNull(col)?.takeIf { it > 0f } ?: defaultWidthChars
        (chars * 7.5f + 10f).coerceIn(56f, 320f).dp
    }
    val headerHeight = 30.dp
    val defaultRowHeight = 42.dp
    val totalWidth = rowHeaderWidth + colWidths.fold(0.dp) { acc, width -> acc + width }
    val horizontal = rememberScrollState()
    var selectedCell by remember(sheet) { mutableStateOf<Pair<Int, Int>?>(null) }
    val context = LocalContext.current
    val mergeByCell = remember(sheet) {
        val map = HashMap<Pair<Int, Int>, SpreadsheetMerge>()
        sheet.merges.forEach { merge ->
            for (row in merge.rowStart..merge.rowEnd) {
                for (col in merge.colStart..merge.colEnd) map[row to col] = merge
            }
        }
        map
    }
    val rowBlocks = remember(sheet) { spreadsheetRowBlocks(sheet.merges, rows) }
    val verticalMerges = remember(sheet) { sheet.merges.filter { it.rowEnd > it.rowStart } }
    fun rowHeightFor(index: Int): Dp = sheet.rowHeights.getOrNull(index)?.takeIf { it > 0f }
        ?.let { (it * 1.333f).dp.coerceIn(42.dp, 240.dp) } ?: defaultRowHeight

    Box(modifier.fillMaxSize().horizontalScroll(horizontal)) {
        Column(Modifier.width(totalWidth).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(headerHeight).background(p.bgSidebar)) {
                Box(
                    modifier = Modifier.width(rowHeaderWidth).fillMaxHeight().border(0.5.dp, p.borderL1),
                    contentAlignment = Alignment.Center,
                ) {}
                for (col in 0 until cols) {
                    Box(
                        modifier = Modifier.width(colWidths[col]).fillMaxHeight().border(0.5.dp, p.borderL1)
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
                items(rowBlocks, key = { it.first }) { block ->
                    val blockHeight = block.fold(0.dp) { acc, index -> acc + rowHeightFor(index) }
                    Box(Modifier.fillMaxWidth().height(blockHeight)) {
                        Column(Modifier.fillMaxWidth()) {
                            for (rowIndex in block) {
                                val row = sheet.rows.getOrNull(rowIndex).orEmpty()
                                val rowHeight = rowHeightFor(rowIndex)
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
                                    var col = 0
                                    while (col < cols) {
                                        val merge = mergeByCell[rowIndex to col]
                                        val spanCols = if (merge != null) (merge.colEnd - merge.colStart + 1).coerceAtMost(cols - col) else 1
                                        if (merge != null && merge.rowEnd > merge.rowStart) {
                                            // 垂直合并（含跨行又跨列）由本行块末尾的 overlay 统一绘制，行内跳过占位。
                                            col += spanCols
                                            continue
                                        }
                                        val covered = merge != null && col > merge.colStart
                                        if (!covered) {
                                            SpreadsheetCellView(
                                                cell = row.getOrNull(col),
                                                width = spanColsWidth(col, spanCols, colWidths),
                                                height = rowHeight,
                                                rowIndex = rowIndex,
                                                colIndex = col,
                                                onSelect = { selectedCell = it },
                                            )
                                        }
                                        col += spanCols
                                    }
                                }
                            }
                        }
                        for (merge in verticalMerges) {
                            if (merge.rowStart !in block) continue
                            val cell = sheet.rows.getOrNull(merge.rowStart)?.getOrNull(merge.colStart)
                            val spanCols = (merge.colEnd - merge.colStart + 1).coerceAtMost(cols - merge.colStart)
                            val x = rowHeaderWidth + spanColsWidth(0, merge.colStart, colWidths)
                            val y = block.takeWhile { it < merge.rowStart }.fold(0.dp) { acc, index -> acc + rowHeightFor(index) }
                            val spanHeight = (merge.rowStart..merge.rowEnd.coerceAtMost(rows - 1))
                                .fold(0.dp) { acc, index -> acc + rowHeightFor(index) }
                            Box(Modifier.offset(x = x, y = y)) {
                                SpreadsheetCellView(
                                    cell = cell,
                                    width = spanColsWidth(merge.colStart, spanCols, colWidths),
                                    height = spanHeight,
                                    rowIndex = merge.rowStart,
                                    colIndex = merge.colStart,
                                    onSelect = { selectedCell = it },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    selectedCell?.let { (rowIndex, colIndex) ->
        val merge = mergeByCell[rowIndex to colIndex]
        val reference = if (merge != null) {
            val start = spreadsheetColumnLabel(merge.colStart) + (merge.rowStart + 1)
            val end = spreadsheetColumnLabel(merge.colEnd) + (merge.rowEnd + 1)
            if (merge.colStart == merge.colEnd && merge.rowStart == merge.rowEnd) start else start + ":" + end
        } else {
            spreadsheetColumnLabel(colIndex) + (rowIndex + 1)
        }
        val cell = sheet.rows.getOrNull(rowIndex)?.getOrNull(colIndex)
        SpreadsheetCellDialog(
            reference = reference,
            cell = cell ?: SpreadsheetCell(""),
            onCopy = { value ->
                runCatching {
                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    manager?.setPrimaryClip(ClipData.newPlainText("单元格 " + reference, value))
                }
                selectedCell = null
            },
            onDismiss = { selectedCell = null },
        )
    }
}


/** 单个单元格的完整绘制（背景/条纹/数据条/边框/图标集/文本）；行内单元格与跨行合并 overlay 共用。 */
@Composable
private fun SpreadsheetCellView(
    cell: SpreadsheetCell?,
    width: Dp,
    height: Dp,
    rowIndex: Int,
    colIndex: Int,
    onSelect: (Pair<Int, Int>) -> Unit,
) {
    val p = LocalDshPalette.current
    val text = cell?.text.orEmpty()
    val numeric = cell?.numeric == true
    val error = cell?.error == true
    val defaultBg = if (rowIndex % 2 == 1) p.bgBase else p.bgBase.copy(alpha = 0.6f)
    val fill = cell?.fillColor?.let { Color(it) }
    val icon = cell?.iconSet?.let { spreadsheetIconVisual(it, cell.iconSetLevel, cell.iconSetCount) }
    val showText = text.isNotEmpty() && cell?.dataBarShowValue != false &&
        (cell?.iconSet == null || cell.iconSetShowValue)
    val valueColor = when {
        error -> p.error
        cell?.textColor != null -> Color(cell.textColor)
        else -> p.textPrimary
    }
    val valueWeight = if (cell?.bold == true) FontWeight.SemiBold else FontWeight.Normal
    val valueStyle = if (cell?.italic == true) FontStyle.Italic else FontStyle.Normal
    val valueMaxLines = if (height >= 56.dp) 3 else 2
    val alignment = when (cell?.align) {
        SpreadsheetAlign.Left -> Alignment.CenterStart
        SpreadsheetAlign.Center -> Alignment.Center
        SpreadsheetAlign.Right -> Alignment.CenterEnd
        null -> if (numeric) Alignment.CenterEnd else Alignment.CenterStart
    }
    val textAlign = when (cell?.align) {
        SpreadsheetAlign.Left -> TextAlign.Start
        SpreadsheetAlign.Center -> TextAlign.Center
        SpreadsheetAlign.Right -> TextAlign.End
        null -> if (numeric) TextAlign.End else TextAlign.Start
    }
    Box(
        modifier = Modifier.width(width).height(height)
            .background(fill ?: defaultBg)
            .drawBehind {
                val fraction = cell?.dataBarFraction
                val barColor = cell?.dataBarColor
                if (fraction != null && barColor != null && fraction > 0f) {
                    drawRect(
                        color = Color(barColor).copy(alpha = 0.42f),
                        topLeft = Offset(0f, 0f),
                        size = Size(size.width * fraction.coerceIn(0f, 1f), size.height),
                    )
                }
            }
            .border(0.5.dp, p.borderL1)
            .drawWithContent {
                drawContent()
                if (cell != null) {
                    cell.borderTop?.let { drawSpreadsheetBorderSide(it, cell.borderTopStyle, 0) }
                    cell.borderRight?.let { drawSpreadsheetBorderSide(it, cell.borderRightStyle, 1) }
                    cell.borderBottom?.let { drawSpreadsheetBorderSide(it, cell.borderBottomStyle, 2) }
                    cell.borderLeft?.let { drawSpreadsheetBorderSide(it, cell.borderLeftStyle, 3) }
                }
            }
            .clickable(enabled = text.isNotEmpty()) { onSelect(rowIndex to colIndex) }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = alignment,
    ) {
        if (icon != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = when (alignment) {
                    Alignment.CenterStart -> Arrangement.Start
                    Alignment.Center -> Arrangement.Center
                    else -> Arrangement.End
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = icon.glyph,
                    color = Color(icon.color),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (showText) {
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = text,
                        color = valueColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = valueWeight,
                        fontStyle = valueStyle,
                        textAlign = TextAlign.Start,
                        maxLines = valueMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (showText) {
            Text(
                text = text,
                color = valueColor,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = valueWeight,
                fontStyle = valueStyle,
                textAlign = textAlign,
                maxLines = valueMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun spanColsWidth(startCol: Int, span: Int, widths: List<Dp>): Dp {
    var total = 0.dp
    for (index in startCol until (startCol + span).coerceAtMost(widths.size)) total += widths[index]
    return total
}


/** 按线型绘制单元格边框；side：0 上 / 1 右 / 2 下 / 3 左。Double 用两条 1dp 细线，虚线/点线用 PathEffect。 */
private fun DrawScope.drawSpreadsheetBorderSide(colorValue: Int, style: SpreadsheetBorderStyle, side: Int) {
    val color = Color(colorValue)
    fun drawAt(distance: Float, strokeWidth: Float, effect: PathEffect?) {
        when (side) {
            0 -> drawLine(color, Offset(0f, distance), Offset(size.width, distance), strokeWidth = strokeWidth, pathEffect = effect)
            1 -> drawLine(color, Offset(size.width - distance, 0f), Offset(size.width - distance, size.height), strokeWidth = strokeWidth, pathEffect = effect)
            2 -> drawLine(color, Offset(0f, size.height - distance), Offset(size.width, size.height - distance), strokeWidth = strokeWidth, pathEffect = effect)
            else -> drawLine(color, Offset(distance, 0f), Offset(distance, size.height), strokeWidth = strokeWidth, pathEffect = effect)
        }
    }
    if (style == SpreadsheetBorderStyle.Double) {
        drawAt(1.dp.toPx(), 1.dp.toPx(), null)
        drawAt(3.5.dp.toPx(), 1.dp.toPx(), null)
        return
    }
    val strokeWidth = when (style) {
        SpreadsheetBorderStyle.Medium -> 2.5.dp.toPx()
        SpreadsheetBorderStyle.Thick -> 3.5.dp.toPx()
        else -> 1.5.dp.toPx()
    }
    val effect = spreadsheetBorderDashPattern(style)?.let { pattern ->
        PathEffect.dashPathEffect(floatArrayOf(pattern[0].dp.toPx(), pattern[1].dp.toPx()), 0f)
    }
    drawAt(strokeWidth / 2f, strokeWidth, effect)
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
