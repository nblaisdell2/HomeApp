package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nblaisdell.home.data.todo.DAY_MINUTES
import com.nblaisdell.home.data.todo.GridBlock
import com.nblaisdell.home.data.todo.GridDay
import com.nblaisdell.home.data.todo.MIN_BLOCK_MINUTES
import com.nblaisdell.home.data.todo.SNAP_MINUTES
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.TrayItem
import com.nblaisdell.home.data.todo.WeekGrid
import com.nblaisdell.home.data.todo.clampBlock
import com.nblaisdell.home.data.todo.formatClock
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.snap
import com.nblaisdell.home.data.todo.startOfWeek
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the Week tab can ask for (HOME-5). */
data class WeekActions(
    /** Show the week containing this date. */
    val onSelectWeek: (LocalDate) -> Unit = {},
    /** Place an occurrence: day, start minute, length. */
    val onPlace: (TodoInstance, LocalDate, Int, Int) -> Unit = { _, _, _, _ -> },
    /** Move or resize a block: id, day, start minute, length. */
    val onUpdate: (String, LocalDate, Int, Int) -> Unit = { _, _, _, _ -> },
    /** Take a block off the plan (the screen offers Undo). */
    val onRemove: (GridBlock) -> Unit = {},
    /** Open the to-do's edit sheet. */
    val onOpenTodo: (String) -> Unit = {},
    val onOpenHours: () -> Unit = {},
    /** Fill this week from last week's plan (HOME-79). */
    val onCopyLastWeek: () -> Unit = {},
    /** Fill this week from the saved typical week. */
    val onApplyTemplate: () -> Unit = {},
    /** Save this week as the typical week. */
    val onSaveTemplate: () -> Unit = {},
    /** Open the review of the week starting on this Monday (HOME-81). */
    val onOpenReview: (LocalDate) -> Unit = {},
)

private val HOUR_HEIGHT = 48.dp
private val MINUTE_HEIGHT = HOUR_HEIGHT / 60
private val GUTTER = 44.dp
private val DAY_HEADER = DateTimeFormatter.ofPattern("EEE", Locale.US)
private val RANGE_START = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val RANGE_END_SAME_MONTH = DateTimeFormatter.ofPattern("d", Locale.US)
private val DAY_CHIP = DateTimeFormatter.ofPattern("EEE d", Locale.US)

/** Something being dragged: a tray item (new block) or an existing block. */
private sealed interface DragSource {
    val minutes: Int
    data class Tray(val item: TrayItem) : DragSource {
        override val minutes: Int get() = item.defaultMinutes
    }
    data class Block(val block: GridBlock) : DragSource {
        override val minutes: Int get() = block.block.minutes
    }
}

/** A drag in progress: [pointer] in root coordinates; the block's top sits [grabMinutes] above it. */
private data class Drag(val source: DragSource, val pointer: Offset, val grabMinutes: Int)

/** Where a drag would drop: a day of the week and a start minute. */
private data class DropTarget(val dayIndex: Int, val startMinute: Int)

/** The block (new or existing) open in the edit sheet. */
private sealed interface Editing {
    data class New(val item: TrayItem, val date: LocalDate, val startMinute: Int) : Editing
    data class Existing(val block: GridBlock) : Editing
}

/**
 * The Week tab (HOME-5): an hourly grid for Monday to Sunday with the to-dos still to place in a
 * tray. Long-press a tray item or a block to drag it into place, drag a block's bottom edge to
 * resize it, or tap: an empty slot to pick what goes there, a block or tray item to set its day,
 * time and length (and remove it).
 */
@Composable
internal fun WeekTab(
    today: LocalDate,
    zone: ZoneId,
    weekStart: LocalDate,
    grid: WeekGrid,
    actions: WeekActions,
    hasTemplate: Boolean = false,
) {
    val density = LocalDensity.current
    val minutePx = with(density) { MINUTE_HEIGHT.toPx() }
    val gutterPx = with(density) { GUTTER.toPx() }
    val scroll = rememberScrollState()

    var drag by remember { mutableStateOf<Drag?>(null) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var editing by remember { mutableStateOf<Editing?>(null) }
    var picking by remember { mutableStateOf<Pair<LocalDate, Int>?>(null) }
    var summaryOpen by remember { mutableStateOf(false) }

    fun targetOf(d: Drag): DropTarget? {
        if (!viewport.contains(d.pointer)) return null
        val columnWidth = (viewport.width - gutterPx) / 7f
        val x = d.pointer.x - viewport.left - gutterPx
        if (x < 0) return null
        val dayIndex = floor(x / columnWidth).toInt().coerceIn(0, 6)
        val contentY = d.pointer.y - viewport.top + scroll.value
        val start = snap((contentY / minutePx).roundToInt() - d.grabMinutes)
        return DropTarget(dayIndex, clampBlock(start, d.source.minutes).first)
    }

    fun drop(d: Drag) {
        val target = targetOf(d) ?: return
        val date = grid.days[target.dayIndex].date
        when (val source = d.source) {
            is DragSource.Tray -> actions.onPlace(source.item.instance, date, target.startMinute, source.minutes)
            is DragSource.Block -> actions.onUpdate(source.block.block.id, date, target.startMinute, source.minutes)
        }
    }

    // Start at the earliest window (6am by default) whenever the week changes.
    LaunchedEffect(weekStart) {
        scroll.scrollTo(((grid.firstMinute - 30).coerceAtLeast(0) * minutePx).roundToInt())
    }
    // Scroll while a drag holds near the top or bottom edge.
    val currentDrag by rememberUpdatedState(drag)
    LaunchedEffect(drag != null) {
        val edge = with(density) { 48.dp.toPx() }
        while (currentDrag != null) {
            val y = currentDrag!!.pointer.y
            val inside = currentDrag!!.pointer.x in viewport.left..viewport.right
            when {
                inside && y in viewport.top..(viewport.top + edge) -> scroll.scrollBy(-12f)
                inside && y in (viewport.bottom - edge)..viewport.bottom -> scroll.scrollBy(12f)
            }
            delay(16)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { rootOrigin = it.positionInRoot() }) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            WeekHeader(
                today = today,
                weekStart = weekStart,
                grid = grid,
                hasTemplate = hasTemplate,
                open = summaryOpen,
                onToggle = { summaryOpen = !summaryOpen },
                actions = actions,
            )
            Row(Modifier.weight(1f).fillMaxWidth()) {
                GridView(
                    grid = grid,
                    today = today,
                    zone = zone,
                    scroll = scroll,
                    dragTarget = drag?.let { d -> targetOf(d)?.let { it to d.source } },
                    draggingId = (drag?.source as? DragSource.Block)?.block?.block?.id,
                    onViewport = { viewport = it },
                    onTapSlot = { date, minute -> picking = date to minute },
                    onTapBlock = { editing = Editing.Existing(it) },
                    onDragBlock = { block, grab, pointer -> drag = Drag(DragSource.Block(block), pointer, grab) },
                    onDragMove = { delta -> drag = drag?.let { it.copy(pointer = it.pointer + delta) } },
                    onDragEnd = { drag?.let(::drop); drag = null },
                    onDragCancel = { drag = null },
                    onResize = { block, minutes -> actions.onUpdate(block.block.id, block.block.date!!, block.block.startMinute, minutes) },
                    modifier = Modifier.weight(1f),
                )
                if (wide) {
                    Tray(
                        items = grid.tray,
                        vertical = true,
                        onTap = { editing = Editing.New(it, defaultDay(it, grid, today), defaultStart(grid, it, today)) },
                        onDragStart = { item, pointer -> drag = Drag(DragSource.Tray(item), pointer, SNAP_MINUTES) },
                        onDragMove = { delta -> drag = drag?.let { it.copy(pointer = it.pointer + delta) } },
                        onDragEnd = { drag?.let(::drop); drag = null },
                        onDragCancel = { drag = null },
                        modifier = Modifier.width(280.dp).fillMaxHeight(),
                    )
                }
            }
            if (!wide) {
                Tray(
                    items = grid.tray,
                    vertical = false,
                    onTap = { editing = Editing.New(it, defaultDay(it, grid, today), defaultStart(grid, it, today)) },
                    onDragStart = { item, pointer -> drag = Drag(DragSource.Tray(item), pointer, SNAP_MINUTES) },
                    onDragMove = { delta -> drag = drag?.let { it.copy(pointer = it.pointer + delta) } },
                    onDragEnd = { drag?.let(::drop); drag = null },
                    onDragCancel = { drag = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // A label under the finger while dragging from the tray, so it's clear what's moving.
        (drag?.source as? DragSource.Tray)?.let { source ->
            val at = drag!!.pointer - rootOrigin
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = typeColor(source.item.todo.type),
                shadowElevation = 6.dp,
                modifier = Modifier.offset { IntOffset(at.x.roundToInt() - 40, at.y.roundToInt() - 80) },
            ) {
                Text(
                    source.item.todo.title,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }

    picking?.let { (date, minute) ->
        SlotPickerSheet(
            date = date,
            minute = minute,
            tray = grid.tray,
            onPick = { item ->
                actions.onPlace(item.instance, date, minute, item.defaultMinutes)
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
    editing?.let { current ->
        BlockSheet(
            editing = current,
            week = grid.days.map { it.date },
            onSave = { date, start, minutes ->
                when (current) {
                    is Editing.New -> actions.onPlace(current.item.instance, date, start, minutes)
                    is Editing.Existing -> actions.onUpdate(current.block.block.id, date, start, minutes)
                }
                editing = null
            },
            onRemove = { (current as? Editing.Existing)?.let { actions.onRemove(it.block) }; editing = null },
            onOpenTodo = { actions.onOpenTodo(it); editing = null },
            onDismiss = { editing = null },
        )
    }
}

/** A tray item's day when placed by tapping: the day it's due, if it's this week and not past, else today or Monday. */
private fun defaultDay(item: TrayItem, grid: WeekGrid, today: LocalDate): LocalDate {
    val dates = grid.days.map { it.date }
    return item.day?.takeIf { it in dates && it >= today } ?: today.takeIf { it in dates } ?: dates.first()
}

/** A tray item's start when placed by tapping: its due time, else 6pm, kept inside the window. */
private fun defaultStart(grid: WeekGrid, item: TrayItem, today: LocalDate): Int {
    val window = grid.days.first { it.date == defaultDay(item, grid, today) }.window
    val due = item.todo.dueTime?.let { it.hour * 60 + it.minute }
    return (due ?: 18 * 60).coerceIn(window.start, (window.end - item.defaultMinutes).coerceAtLeast(window.start))
}

/**
 * Start the week from last week or the typical week, or save this week as the typical week
 * (HOME-79). Saving over an existing typical week asks first.
 */
@Composable
private fun WeekMenu(hasTemplate: Boolean, weekHasBlocks: Boolean, onReviewLastWeek: () -> Unit, actions: WeekActions) {
    var open by remember { mutableStateOf(false) }
    var confirmingSave by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Week options") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Review last week") },
                onClick = {
                    open = false
                    onReviewLastWeek()
                },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Copy last week") },
                onClick = {
                    open = false
                    actions.onCopyLastWeek()
                },
            )
            DropdownMenuItem(
                text = { Text("Apply typical week") },
                enabled = hasTemplate,
                onClick = {
                    open = false
                    actions.onApplyTemplate()
                },
            )
            DropdownMenuItem(
                text = { Text("Save as typical week") },
                enabled = weekHasBlocks,
                onClick = {
                    open = false
                    if (hasTemplate) confirmingSave = true else actions.onSaveTemplate()
                },
            )
        }
    }
    if (confirmingSave) {
        AlertDialog(
            onDismissRequest = { confirmingSave = false },
            title = { Text("Replace your typical week?") },
            text = { Text("This week's blocks become the typical week. The one you saved before is replaced.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingSave = false
                    actions.onSaveTemplate()
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { confirmingSave = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun WeekHeader(
    today: LocalDate,
    weekStart: LocalDate,
    grid: WeekGrid,
    hasTemplate: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    actions: WeekActions,
) {
    val plan = grid.summary
    val end = weekStart.plusDays(6)
    val range = weekStart.format(RANGE_START) + " – " +
        if (end.month == weekStart.month) end.format(RANGE_END_SAME_MONTH) else end.format(RANGE_START)
    Column(Modifier.fillMaxWidth().padding(horizontal = HomeTheme.spacing.small)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.onSelectWeek(weekStart.minusDays(7)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous week")
            }
            Text(range, style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { actions.onSelectWeek(weekStart.plusDays(7)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next week")
            }
            if (weekStart != today.startOfWeek()) {
                TextButton(onClick = { actions.onSelectWeek(today) }) { Text("This week") }
            }
            Spacer(Modifier.weight(1f))
            WeekMenu(
                hasTemplate = hasTemplate,
                weekHasBlocks = grid.days.any { it.blocks.isNotEmpty() },
                onReviewLastWeek = { actions.onOpenReview(weekStart.minusWeeks(1)) },
                actions = actions,
            )
            IconButton(onClick = onToggle) {
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (open) "Hide the week's budget" else "Show the week's budget",
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Show the week's budget", onClick = onToggle)
                .padding(horizontal = HomeTheme.spacing.small, vertical = HomeTheme.spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    !plan.hoursSet -> "${formatMinutes(plan.plannedMinutes)} planned"
                    plan.overbooked -> "Overbooked by ${formatMinutes(plan.leftMinutes)}"
                    plan.leftMinutes == 0 -> "Fully planned"
                    else -> "${formatMinutes(plan.leftMinutes)} left"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (plan.hoursSet && plan.overbooked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(120.dp),
            )
            TimeBudgetBar(plan.minutesByType, plan.availableMinutes, Modifier.weight(1f), height = 8.dp)
        }
        if (open) {
            Column(
                Modifier.padding(HomeTheme.spacing.small),
                verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small),
            ) {
                BudgetCard("Blocks this week", plan, onOpenHours = actions.onOpenHours, onEditDayHours = null)
                if (plan.typeTargets.isNotEmpty() || plan.todoTargets.isNotEmpty()) TargetsCard(plan)
            }
        }
    }
}

@Composable
private fun GridView(
    grid: WeekGrid,
    today: LocalDate,
    zone: ZoneId,
    scroll: ScrollState,
    dragTarget: Pair<DropTarget, DragSource>?,
    draggingId: String?,
    onViewport: (Rect) -> Unit,
    onTapSlot: (LocalDate, Int) -> Unit,
    onTapBlock: (GridBlock) -> Unit,
    onDragBlock: (GridBlock, grabMinutes: Int, pointer: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onResize: (GridBlock, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = HomeTheme.spacing.extraSmall)) {
            Spacer(Modifier.width(GUTTER))
            grid.days.forEach { day ->
                val isToday = day.date == today
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        day.date.format(DAY_HEADER),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        day.date.dayOfMonth.toString(),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isToday) FontWeight.Bold else null,
                        color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        HorizontalDivider()
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { onViewport(it.boundsInRoot()) },
        ) {
            Row(Modifier.fillMaxWidth().verticalScroll(scroll).height(HOUR_HEIGHT * 24)) {
                HourGutter()
                grid.days.forEachIndexed { index, day ->
                    DayColumn(
                        day = day,
                        isToday = day.date == today,
                        zone = zone,
                        ghost = dragTarget?.takeIf { it.first.dayIndex == index }?.let { (target, source) ->
                            target.startMinute to source.minutes
                        },
                        draggingId = draggingId,
                        onTapSlot = { onTapSlot(day.date, it) },
                        onTapBlock = onTapBlock,
                        onDragBlock = onDragBlock,
                        onDragMove = onDragMove,
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel,
                        onResize = onResize,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HourGutter() {
    Column(Modifier.width(GUTTER)) {
        for (hour in 0 until 24) {
            Box(Modifier.height(HOUR_HEIGHT).fillMaxWidth()) {
                if (hour > 0) {
                    Text(
                        formatClock(hour * 60).replace(":00", ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth().padding(end = 4.dp).offset(y = (-7).dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayColumn(
    day: GridDay,
    isToday: Boolean,
    zone: ZoneId,
    ghost: Pair<Int, Int>?,
    draggingId: String?,
    onTapSlot: (Int) -> Unit,
    onTapBlock: (GridBlock) -> Unit,
    onDragBlock: (GridBlock, grabMinutes: Int, pointer: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onResize: (GridBlock, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val minutePx = with(density) { MINUTE_HEIGHT.toPx() }
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val outside = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val nowColor = MaterialTheme.colorScheme.error
    val nowMinute = if (isToday) LocalTime.now(zone).let { it.hour * 60 + it.minute } else null
    val tapSlot by rememberUpdatedState(onTapSlot)

    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .drawBehind {
                // Shade the hours outside the day's window, then the hour lines.
                drawRect(outside, size = size.copy(height = day.window.start * minutePx))
                drawRect(outside, topLeft = Offset(0f, day.window.end * minutePx), size = size.copy(height = (DAY_MINUTES - day.window.end) * minutePx))
                drawLine(lineColor, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 1f)
                for (hour in 1 until 24) {
                    val y = hour * 60 * minutePx
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
                nowMinute?.let { drawLine(nowColor, Offset(0f, it * minutePx), Offset(size.width, it * minutePx), strokeWidth = 4f) }
            }
            .pointerInput(day.date) {
                detectTapGestures { offset ->
                    val minute = (floor(offset.y / minutePx / 30).toInt() * 30).coerceIn(0, DAY_MINUTES - 30)
                    tapSlot(minute)
                }
            },
    ) {
        val columnWidth = maxWidth
        day.blocks.forEach { block ->
            BlockView(
                block = block,
                laneWidth = columnWidth / block.lanes,
                dragging = block.block.id == draggingId,
                onTap = { onTapBlock(block) },
                onDragStart = onDragBlock,
                onDragMove = onDragMove,
                onDragEnd = onDragEnd,
                onDragCancel = onDragCancel,
                onResize = { onResize(block, it) },
            )
        }
        ghost?.let { (start, minutes) ->
            Box(
                Modifier
                    .offset(y = MINUTE_HEIGHT * start)
                    .height(MINUTE_HEIGHT * minutes)
                    .fillMaxWidth()
                    .padding(1.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(4.dp)),
            ) {
                Text(
                    formatClock(start),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(2.dp),
                )
            }
        }
    }
}

@Composable
private fun BlockView(
    block: GridBlock,
    laneWidth: androidx.compose.ui.unit.Dp,
    dragging: Boolean,
    onTap: () -> Unit,
    onDragStart: (GridBlock, grabMinutes: Int, pointer: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onResize: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val minutePx = with(density) { MINUTE_HEIGHT.toPx() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Gesture handlers outlive recompositions; read the latest block and callbacks.
    val current by rememberUpdatedState(block)
    val startDrag by rememberUpdatedState(onDragStart)
    val moveDrag by rememberUpdatedState(onDragMove)
    val endDrag by rememberUpdatedState(onDragEnd)
    val cancelDrag by rememberUpdatedState(onDragCancel)
    val resize by rememberUpdatedState(onResize)
    // A resize in progress: the length shown while the bottom edge is dragged.
    var resizing by remember(block.block.id, block.block.minutes) { mutableStateOf<Float?>(null) }
    val b = block.block
    val shownMinutes = resizing?.let { snap((b.minutes + it / minutePx).roundToInt()).coerceIn(MIN_BLOCK_MINUTES, DAY_MINUTES - b.startMinute) }
        ?: b.minutes
    val color = typeColor(block.type)
    val label = "${block.todo.title}, ${formatClock(b.startMinute)} to ${formatClock(b.startMinute + shownMinutes)}" +
        if (block.done) ", done" else ""

    Box(
        Modifier
            .offset(x = laneWidth * block.lane, y = MINUTE_HEIGHT * b.startMinute)
            .width(laneWidth)
            .height(MINUTE_HEIGHT * shownMinutes)
            .padding(1.dp)
            .alpha(if (dragging) 0.35f else if (block.done) 0.55f else 1f)
            .clip(RoundedCornerShape(4.dp))
            .background(color)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .semantics { contentDescription = label }
            .pointerInput(b.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset -> startDrag(current, (offset.y / minutePx).roundToInt(), origin + offset) },
                    onDrag = { change, amount ->
                        change.consume()
                        moveDrag(amount)
                    },
                    onDragEnd = { endDrag() },
                    onDragCancel = { cancelDrag() },
                )
            }
            .clickable(onClickLabel = "Edit block", onClick = onTap),
    ) {
        Text(
            block.todo.title,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            maxLines = if (shownMinutes >= 45) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
        )
        // Bottom edge: drag to resize.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(12.dp)
                .pointerInput(b.id, b.minutes) {
                    detectVerticalDragGestures(
                        onDragStart = { resizing = 0f },
                        onVerticalDrag = { change, amount ->
                            change.consume()
                            resizing = (resizing ?: 0f) + amount
                        },
                        onDragEnd = {
                            val minutes = shownMinutesFor(b.minutes, b.startMinute, resizing ?: 0f, minutePx)
                            resizing = null
                            if (minutes != b.minutes) resize(minutes)
                        },
                        onDragCancel = { resizing = null },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(width = 16.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.7f)))
        }
    }
}

private fun shownMinutesFor(minutes: Int, start: Int, dragPx: Float, minutePx: Float): Int =
    snap((minutes + dragPx / minutePx).roundToInt()).coerceIn(MIN_BLOCK_MINUTES, DAY_MINUTES - start)

@Composable
private fun Tray(
    items: List<TrayItem>,
    vertical: Boolean,
    onTap: (TrayItem) -> Unit,
    onDragStart: (TrayItem, pointer: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier, tonalElevation = 2.dp) {
        Column {
            Text(
                if (items.isEmpty()) "Everything this week is placed" else "To place · ${items.size} (hold and drag, or tap)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.extraSmall),
            )
            val chip: @Composable (TrayItem) -> Unit = { item ->
                TrayChip(item, onTap = { onTap(item) }, onDragStart = onDragStart, onDragMove = onDragMove, onDragEnd = onDragEnd, onDragCancel = onDragCancel)
            }
            if (vertical) {
                LazyColumn(
                    contentPadding = PaddingValues(HomeTheme.spacing.small),
                    verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small),
                ) { items(items, key = { it.instance.id }) { chip(it) } }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = HomeTheme.spacing.small, vertical = HomeTheme.spacing.small),
                    horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small),
                ) { items(items, key = { it.instance.id }) { chip(it) } }
            }
        }
    }
}

@Composable
private fun TrayChip(
    item: TrayItem,
    onTap: () -> Unit,
    onDragStart: (TrayItem, pointer: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val current by rememberUpdatedState(item)
    val startDrag by rememberUpdatedState(onDragStart)
    val moveDrag by rememberUpdatedState(onDragMove)
    val endDrag by rememberUpdatedState(onDragEnd)
    val cancelDrag by rememberUpdatedState(onDragCancel)
    Surface(
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(item.instance.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset -> startDrag(current, origin + offset) },
                    onDrag = { change, amount ->
                        change.consume()
                        moveDrag(amount)
                    },
                    onDragEnd = { endDrag() },
                    onDragCancel = { cancelDrag() },
                )
            }
            .clickable(onClickLabel = "Choose a time for ${item.todo.title}", onClick = onTap),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(typeColor(item.todo.type)))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(item.todo.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(formatMinutes(item.defaultMinutes), item.day?.format(DAY_CHIP)).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Tap on an empty slot: pick which to-do goes there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotPickerSheet(
    date: LocalDate,
    minute: Int,
    tray: List<TrayItem>,
    onPick: (TrayItem) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            "${date.format(DAY_CHIP)}, ${formatClock(minute)}",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = HomeTheme.spacing.medium),
        )
        if (tray.isEmpty()) {
            Text(
                "Nothing left to place this week.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(HomeTheme.spacing.medium),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = HomeTheme.spacing.large)) {
            items(tray, key = { it.instance.id }) { item ->
                ListItem(
                    headlineContent = { Text(item.todo.title) },
                    supportingContent = {
                        Text(listOfNotNull(item.todo.type.label, formatMinutes(item.defaultMinutes), item.day?.let { "due ${it.format(DAY_CHIP)}" }).joinToString(" · "))
                    },
                    leadingContent = { Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(typeColor(item.todo.type))) },
                    modifier = Modifier.clickable { onPick(item) },
                )
            }
        }
    }
}

/** Set a block's day, start and length; for an existing block, also remove it or open its to-do. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BlockSheet(
    editing: Editing,
    week: List<LocalDate>,
    onSave: (LocalDate, Int, Int) -> Unit,
    onRemove: () -> Unit,
    onOpenTodo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val todo = when (editing) {
        is Editing.New -> editing.item.todo
        is Editing.Existing -> editing.block.todo
    }
    var date by remember(editing) {
        mutableStateOf(
            when (editing) {
                is Editing.New -> editing.date
                is Editing.Existing -> editing.block.block.date!!
            },
        )
    }
    var start by remember(editing) {
        mutableStateOf(
            when (editing) {
                is Editing.New -> editing.startMinute
                is Editing.Existing -> editing.block.block.startMinute
            },
        )
    }
    var minutes by remember(editing) {
        mutableStateOf(
            when (editing) {
                is Editing.New -> editing.item.defaultMinutes
                is Editing.Existing -> editing.block.block.minutes
            },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = HomeTheme.spacing.medium).padding(bottom = HomeTheme.spacing.large),
            verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(typeColor(todo.type)))
                Spacer(Modifier.width(8.dp))
                Text(todo.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                week.forEach { day ->
                    FilterChip(selected = day == date, onClick = { date = day }, label = { Text(day.format(DAY_CHIP)) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Starts", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(72.dp))
                IconButton(onClick = { start = (start - SNAP_MINUTES).coerceAtLeast(0) }, enabled = start > 0) {
                    Icon(Icons.Filled.Remove, contentDescription = "Earlier")
                }
                Text(formatClock(start), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.width(96.dp))
                IconButton(
                    onClick = {
                        start = (start + SNAP_MINUTES).coerceAtMost(DAY_MINUTES - MIN_BLOCK_MINUTES)
                        minutes = minutes.coerceAtMost(DAY_MINUTES - start)
                    },
                    enabled = start < DAY_MINUTES - MIN_BLOCK_MINUTES,
                ) { Icon(Icons.Filled.Add, contentDescription = "Later") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Length", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(72.dp))
                MinutesStepper(
                    minutes,
                    onChange = { minutes = it.coerceAtLeast(MIN_BLOCK_MINUTES) },
                    max = DAY_MINUTES - start,
                    step = SNAP_MINUTES,
                )
            }
            Text(
                "${formatClock(start)} – ${formatClock(start + minutes)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                FilledTonalButton(onClick = { onSave(date, start, minutes) }) {
                    Text(if (editing is Editing.New) "Place" else "Save")
                }
                if (editing is Editing.Existing) {
                    OutlinedButton(onClick = onRemove) { Text("Remove") }
                    TextButton(onClick = { onOpenTodo(todo.id) }) { Text("Edit to-do") }
                }
            }
        }
    }
}
