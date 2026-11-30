@file:OptIn(ExperimentalFoundationApi::class)

package app.kept.ui.detail

import android.graphics.Bitmap
import app.kept.data.db.CaptureSource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kept.core.deadlines.ReminderKind
import app.kept.core.parser.model.Money
import app.kept.data.db.ItemEntity
import app.kept.data.db.ReminderEntity
import app.kept.ui.components.IconTile
import app.kept.ui.components.SectionLabel
import app.kept.ui.components.enterRise
import app.kept.ui.components.glassBar
import app.kept.ui.components.glassSource
import app.kept.ui.components.keptClickable
import app.kept.ui.home.daysLabel
import app.kept.ui.theme.Kept
import app.kept.ui.theme.KeptIcons
import dev.chrisbanes.haze.HazeState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm", Locale.getDefault())

/**
 * A saved receipt at a glance: the photo (tap to zoom), what was bought, where each deadline stands,
 * which reminders are coming, and Edit / Delete.
 */
@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    notificationsOn: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val k = Kept.colors
    val haze = remember { HazeState() }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var zoomPage by remember { mutableStateOf<Int?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val r = state.receipt
    val today = LocalDate.now()

    Box(Modifier.fillMaxSize().background(k.background)) {
        Column(
            Modifier
                .fillMaxSize()
                .glassSource(haze)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = top + 76.dp, bottom = bottom + 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Receipts typed in by hand have no photo to show.
            if (pages.isNotEmpty() || (r != null && r.source != CaptureSource.MANUAL)) {
                Photos(pages, onOpen = { zoomPage = it }, modifier = Modifier.enterRise(0, baseMs = 0))
            }
            if (r != null) {
                Summary(state, today, Modifier.enterRise(1, baseMs = 0, stepMs = 70))
                ReturnCard(state, today, viewModel, Modifier.enterRise(2, baseMs = 0, stepMs = 70))
                WarrantyCard(state.main, r.purchaseDate, today, Modifier.enterRise(3, baseMs = 0, stepMs = 70))
                if (state.upcoming.isNotEmpty()) RemindersCard(state.upcoming, notificationsOn, Modifier.enterRise(4, baseMs = 0, stepMs = 70))
                if (state.items.size > 1 || state.items.any { it.serialNumber != null || it.totalPriceMinor != null }) {
                    ItemsCard(state.items, r.currency ?: "USD", Modifier.enterRise(5, baseMs = 0, stepMs = 70))
                }
            } else if (state.loaded) {
                Text("This receipt was deleted.", style = MaterialTheme.typography.bodyMedium, color = k.muted)
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .glassBar(haze)
                .drawBehind { drawLine(k.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
                .padding(top = top)
                .height(64.dp)
                .padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(KeptIcons.Back, contentDescription = "Back", tint = k.ink) }
            Text(
                r?.merchantName ?: "Receipt",
                style = MaterialTheme.typography.titleMedium,
                color = k.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onEdit, enabled = r != null) { Icon(KeptIcons.Edit, contentDescription = "Edit receipt", tint = k.ink) }
            IconButton(onClick = { confirmDelete = true }, enabled = r != null) { Icon(KeptIcons.Trash, contentDescription = "Delete receipt", tint = k.muted) }
        }
    }

    zoomPage?.let { index -> ZoomViewer(viewModel, index, pages.getOrNull(index), onClose = { zoomPage = null }) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this receipt?") },
            text = { Text("The photo and details are removed from this phone, and its reminders stop. You can undo right after.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete", color = k.soon) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = k.surface,
        )
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Kept.colors.surface).padding(16.dp)) { content() }
}

@Composable
private fun Photos(pages: List<Bitmap>, onOpen: (Int) -> Unit, modifier: Modifier) {
    val k = Kept.colors
    Box(modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(26.dp)).background(k.surface2), contentAlignment = Alignment.Center) {
        if (pages.isEmpty()) {
            Icon(KeptIcons.forCategory(null), contentDescription = null, tint = k.muted, modifier = Modifier.size(44.dp))
        } else {
            val pager = rememberPagerState { pages.size }
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                Image(
                    pages[i].asImageBitmap(),
                    contentDescription = "Receipt photo, page ${i + 1} of ${pages.size}. Double tap to zoom.",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize().keptClickable(pressed = 0.99f) { onOpen(i) },
                )
            }
            if (pages.size > 1) {
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(pages.size) { i ->
                        Box(Modifier.size(if (i == pager.currentPage) 9.dp else 7.dp).clip(CircleShape).background(if (i == pager.currentPage) k.accent else Color.White.copy(alpha = 0.7f)))
                    }
                }
            }
            Text(
                "Tap to zoom",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun ZoomViewer(viewModel: DetailViewModel, index: Int, preview: Bitmap?, onClose: () -> Unit) {
    var full by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(index) { full = viewModel.fullPage(index) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val shown by animateFloatAsState(scale, label = "zoom")
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            (full ?: preview)?.let { bmp ->
                Image(
                    bmp.asImageBitmap(),
                    contentDescription = "Receipt photo, zoomable",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                offset = if (scale <= 1f) Offset.Zero else offset + pan
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                            })
                        }
                        .graphicsLayer { scaleX = shown; scaleY = shown; translationX = offset.x; translationY = offset.y },
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopStart).padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, start = 8.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
            ) { Icon(KeptIcons.Close, contentDescription = "Close photo", tint = Color.White) }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    val k = Kept.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = k.muted, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall, color = k.ink)
    }
}

@Composable
private fun Summary(state: DetailUiState, today: LocalDate, modifier: Modifier) {
    val k = Kept.colors
    val r = state.receipt ?: return
    val name = state.items.singleOrNull()?.name?.takeIf { it != r.merchantName }
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(KeptIcons.forCategory(state.main?.category ?: r.category), size = 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name ?: r.merchantName ?: "Receipt", style = MaterialTheme.typography.titleLarge, color = k.ink)
                if (name != null) r.merchantName?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = k.muted) }
            }
        }
        Spacer(Modifier.height(8.dp))
        r.purchaseDate?.let { d ->
            val ago = ChronoUnit.DAYS.between(d, today)
            Fact("Bought", d.format(LONG) + when (ago) { 0L -> " · today"; 1L -> " · yesterday"; else -> "" })
        }
        r.totalMinor?.let { Fact("Total", Money(it, r.currency ?: "USD").toDecimal().toPlainString() + " " + (r.currency ?: "")) }
        r.paymentLabel?.let { Fact("Paid with", it) }
        r.orderNumber?.let { Fact("Order number", it) }
        (state.main?.category ?: r.category)?.let { c -> Fact("Category", c.name.lowercase().replaceFirstChar { it.titlecase() }) }
    }
}

@Composable
private fun StatusHeader(icon: ImageVector, kind: String, title: String, subtitle: String?, soon: Boolean = false) {
    val k = Kept.colors
    Row(verticalAlignment = Alignment.Top) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(kind, style = MaterialTheme.typography.bodySmall, color = k.muted)
            Text(title, style = MaterialTheme.typography.titleLarge, color = k.ink, modifier = Modifier.padding(top = 2.dp))
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (soon) k.soon else k.muted, modifier = Modifier.padding(top = 1.dp)) }
        }
    }
}

@Composable
private fun ActionPill(text: String, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val k = Kept.colors
    Box(
        modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(if (filled) k.accent else k.accentContainer)
            .keptClickable(pressed = 0.95f, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (filled) k.onAccent else k.accent) }
}

@Composable
private fun ReturnCard(state: DetailUiState, today: LocalDate, vm: DetailViewModel, modifier: Modifier) {
    val item = state.main ?: return
    val haptics = LocalHapticFeedback.current
    val by = item.returnBy
    val left = by?.let { ChronoUnit.DAYS.between(today, it) }
    Card(modifier) {
        when {
            state.allReturned -> {
                StatusHeader(KeptIcons.ReturnArrow, "Return", "Returned", "Kept stopped tracking it.")
                Row(Modifier.padding(top = 12.dp)) { ActionPill("Undo", filled = false) { vm.undoReturned() } }
            }
            item.noReturns -> StatusHeader(KeptIcons.ReturnArrow, "Return window", "No returns", "Marked as final sale.")
            item.returnResolved -> {
                StatusHeader(KeptIcons.ReturnArrow, "Return window", "You're keeping it", "No more return reminders.")
                Row(Modifier.padding(top = 12.dp)) { ActionPill("Undo", filled = false) { vm.undoKeep() } }
            }
            by == null -> StatusHeader(KeptIcons.ReturnArrow, "Return window", "Not set", "Tap Edit to add how long you can return it.")
            left!! < 0 -> StatusHeader(KeptIcons.ReturnArrow, "Return window", "Closed", "Closed on ${by.format(DAY)}.")
            else -> {
                StatusHeader(
                    KeptIcons.ReturnArrow, "Return window", "Return by ${by.format(DAY)}",
                    if (left == 0L) "Last day today" else "${daysLabel(left)} left", soon = left <= 7,
                )
                item.returnNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Kept.colors.muted, modifier = Modifier.padding(start = 56.dp, top = 4.dp)) }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionPill("Keeping it", filled = true, modifier = Modifier.weight(1f)) { haptics.performHapticFeedback(HapticFeedbackType.Confirm); vm.keep() }
                    ActionPill("Returned it", filled = false, modifier = Modifier.weight(1f)) { haptics.performHapticFeedback(HapticFeedbackType.Confirm); vm.returned() }
                }
            }
        }
    }
}

@Composable
private fun WarrantyCard(item: ItemEntity?, bought: LocalDate?, today: LocalDate, modifier: Modifier) {
    item ?: return
    val k = Kept.colors
    Card(modifier) {
        val ends = item.warrantyEnds
        when {
            item.lifetimeWarranty -> StatusHeader(KeptIcons.Shield, "Warranty", "Lifetime warranty", item.warrantyNote)
            ends == null -> StatusHeader(KeptIcons.Shield, "Warranty", "No warranty", "Tap Edit if it came with one.")
            ends.isBefore(today) -> StatusHeader(KeptIcons.Shield, "Warranty", "Ended", "Ended on ${ends.format(DAY)}.")
            else -> {
                val left = ChronoUnit.DAYS.between(today, ends)
                StatusHeader(KeptIcons.Shield, "Warranty", "Covered until ${ends.format(LONG)}", "${daysLabel(left)} left", soon = left <= 30)
                if (bought != null) {
                    val span = ChronoUnit.DAYS.between(bought, ends).coerceAtLeast(1)
                    val used = ((span - left).toFloat() / span).coerceIn(0.02f, 1f)
                    Box(Modifier.padding(start = 56.dp, top = 12.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(k.line)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(used).clip(CircleShape).background(if (left <= 30) k.soon else k.accent))
                    }
                }
                item.serialNumber?.let { Text("Serial number: $it", style = MaterialTheme.typography.bodySmall, color = k.muted, modifier = Modifier.padding(start = 56.dp, top = 10.dp)) }
            }
        }
    }
}

@Composable
private fun RemindersCard(upcoming: List<ReminderEntity>, notificationsOn: Boolean, modifier: Modifier) {
    val k = Kept.colors
    Column(modifier) {
        SectionLabel("Coming up")
        Card {
            if (!notificationsOn) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(k.checkContainer).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(KeptIcons.Warning, contentDescription = null, tint = k.check, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Notifications are off, so these won't show. Turn them on in Settings.", style = MaterialTheme.typography.labelLarge, color = k.check)
                }
                Spacer(Modifier.height(8.dp))
            }
            upcoming.take(5).forEachIndexed { i, rem ->
                if (i > 0) Box(Modifier.padding(start = 34.dp).fillMaxWidth().height(1.dp).background(k.line))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(KeptIcons.Bell, contentDescription = null, tint = k.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${rem.fireAt.toLocalDate().format(DAY)} at ${rem.fireAt.toLocalTime().format(TIME)}", style = MaterialTheme.typography.titleSmall, color = k.ink)
                        val what = if (rem.kind == ReminderKind.RETURN) "Return" else "Warranty"
                        val before = when (rem.daysBefore) { 0 -> "on the day"; 1 -> "1 day before"; else -> "${rem.daysBefore} days before" }
                        Text("$what reminder · $before", style = MaterialTheme.typography.bodySmall, color = k.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemsCard(items: List<ItemEntity>, currency: String, modifier: Modifier) {
    val k = Kept.colors
    Column(modifier) {
        SectionLabel(if (items.size == 1) "Item" else "${items.size} items")
        Card {
            items.forEachIndexed { i, it ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(k.line))
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text((if (it.quantity > 1) "${it.quantity} × " else "") + it.name, style = MaterialTheme.typography.titleSmall, color = k.ink)
                        it.serialNumber?.let { s -> Text("Serial $s", style = MaterialTheme.typography.bodySmall, color = k.muted) }
                    }
                    it.totalPriceMinor?.let { p -> Text(Money(p, currency).toDecimal().toPlainString(), style = MaterialTheme.typography.bodyMedium, color = k.muted) }
                }
            }
        }
    }
}
