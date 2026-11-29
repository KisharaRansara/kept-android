package app.kept.ui.detail

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.kept.AppContainer
import app.kept.data.db.AttachmentKind
import app.kept.data.db.ItemEntity
import app.kept.data.db.ItemState
import app.kept.data.db.ReceiptEntity
import app.kept.data.db.ReminderEntity
import app.kept.data.db.ReminderStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class DetailUiState(
    val loaded: Boolean = false,
    val receipt: ReceiptEntity? = null,
    val items: List<ItemEntity> = emptyList(),
    /** Reminders still to come, soonest first. */
    val upcoming: List<ReminderEntity> = emptyList(),
) {
    /** Deadlines are saved the same on every item of a receipt; the first item stands for them. */
    val main: ItemEntity? get() = items.firstOrNull()
    val allReturned: Boolean get() = items.isNotEmpty() && items.all { it.state == ItemState.RETURNED }
}

/** One saved receipt: everything about it, plus the photos. */
class DetailViewModel(private val container: AppContainer, val receiptId: String) : ViewModel() {
    private val db = container.database

    val state: StateFlow<DetailUiState> = combine(
        db.receiptDao().observe(receiptId),
        db.itemDao().observeForReceipt(receiptId),
        db.reminderDao().observeForReceipt(receiptId),
    ) { r, items, reminders ->
        DetailUiState(
            loaded = true,
            receipt = r,
            items = items,
            upcoming = reminders.filter { it.status in ACTIVE }.distinctBy { it.fireAt to it.kind },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    /** Receipt photos, scaled for the screen. Loaded once. */
    private val _pages = MutableStateFlow<List<Bitmap>>(emptyList())
    val pages: StateFlow<List<Bitmap>> = _pages

    init {
        viewModelScope.launch {
            _pages.value = withContext(Dispatchers.IO) {
                db.attachmentDao().forReceipt(receiptId)
                    .filter { it.kind == AttachmentKind.PAGE_IMAGE }
                    .mapNotNull { decode(container.attachments.resolve(it.relativePath), maxWidth = 1600) }
            }
        }
    }

    /** Full-resolution page for the zoom view. */
    suspend fun fullPage(index: Int): Bitmap? = withContext(Dispatchers.IO) {
        val page = db.attachmentDao().forReceipt(receiptId).filter { it.kind == AttachmentKind.PAGE_IMAGE }.getOrNull(index)
            ?: return@withContext null
        decode(container.attachments.resolve(page.relativePath), maxWidth = 3000)
    }

    /** "Keeping it" for every item on the receipt. */
    fun keep() = viewModelScope.launch { state.value.items.forEach { container.repository.markKeeping(it.id) } }

    fun undoKeep() = viewModelScope.launch { state.value.items.forEach { container.repository.undoKeeping(it.id) } }

    /** "Returned it" for every item on the receipt. */
    fun returned() = viewModelScope.launch { state.value.items.forEach { container.repository.markReturned(it.id) } }

    fun undoReturned() = viewModelScope.launch { state.value.items.forEach { container.repository.undoReturned(it.id, ItemState.KEPT) } }

    companion object {
        private val ACTIVE = setOf(ReminderStatus.PENDING, ReminderStatus.HANDED_TO_OS, ReminderStatus.SNOOZED)

        fun factory(container: AppContainer, receiptId: String) =
            viewModelFactory { initializer { DetailViewModel(container, receiptId) } }

        fun decode(file: File, maxWidth: Int): Bitmap? {
            if (!file.exists()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxWidth) sample *= 2
            return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
