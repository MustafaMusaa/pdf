package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.EditorPageItem
import com.example.data.PageSource
import com.example.data.PdfLibraryRepository
import com.example.ui.components.BusyProgressDialog
import com.example.ui.components.EditorialBadge
import com.example.ui.components.ErrorAlertDialog
import com.example.ui.components.FileNameInputDialog
import com.example.ui.components.SaveModeDialog
import com.example.ui.components.findGridTargetIndex
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.viewmodel.PageEditorViewModel
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorScreen(
    viewModel: PageEditorViewModel,
    repository: PdfLibraryRepository,
    onBack: () -> Unit,
    onSaved: (File, Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    var showAddSheet by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showExtractDialog by remember { mutableStateOf(false) }
    var showUnsavedExitDialog by remember { mutableStateOf(false) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    // Grid drag state
    val itemBounds = remember { mutableStateMapOf<Int, Pair<IntOffset, IntSize>>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val selectedCount = state.pages.count { it.isSelected }

    val handleBack = {
        if (state.hasUnsavedChanges) {
            showUnsavedExitDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) { handleBack() }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addImages(uris)
    }

    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.addPagesFromPdf(it) }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null) {
            viewModel.addCameraFile(file)
        } else {
            file?.delete()
        }
    }

    LaunchedEffect(state.lastSavedFile) {
        state.lastSavedFile?.let { file ->
            viewModel.consumeSaved()
            onSaved(file, false)
        }
    }

    LaunchedEffect(state.lastExtractedFile) {
        state.lastExtractedFile?.let { file ->
            viewModel.consumeExtracted()
            onSaved(file, true)
        }
    }

    LaunchedEffect(state.lastPageDeleteWarning) {
        if (state.lastPageDeleteWarning) {
            viewModel.consumeLastPageWarning()
            onShowMessage(strings.lastPageDeleteError)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(onClick = handleBack, modifier = Modifier.testTag("editor_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (selectedCount > 0) strings.selectedCount(selectedCount) else strings.editorTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.sourceDisplayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.undo() },
                        enabled = state.undoStackSize > 0,
                        modifier = Modifier.testTag("editor_undo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = strings.undo)
                    }
                    IconButton(
                        onClick = {
                            if (selectedCount == state.pages.size) viewModel.clearSelection()
                            else viewModel.selectAll()
                        },
                        enabled = state.pages.isNotEmpty(),
                        modifier = Modifier.testTag("editor_select_all_button")
                    ) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = strings.selectAll)
                    }
                    IconButton(
                        onClick = { showSaveDialog = true },
                        enabled = state.pages.isNotEmpty(),
                        modifier = Modifier.testTag("editor_save_button")
                    ) {
                        Icon(
                            Icons.Rounded.Save,
                            contentDescription = strings.save,
                            tint = if (state.hasUnsavedChanges) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedCount > 0) {
                        Button(
                            onClick = { showExtractDialog = true },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("editor_extract_button")
                        ) {
                            Icon(Icons.Outlined.FileCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.extractSelected)
                        }
                        IconButton(
                            onClick = { viewModel.rotateSelected() },
                            modifier = Modifier.testTag("editor_rotate_selected_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = strings.rotate)
                        }
                        IconButton(
                            onClick = { viewModel.deleteSelected() },
                            modifier = Modifier.testTag("editor_delete_selected_button")
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = strings.delete,
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        Button(
                            onClick = { showAddSheet = true },
                            modifier = Modifier
                                .height(48.dp)
                                .weight(1f)
                                .testTag("editor_add_pages_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.addPages)
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Surface(
                            onClick = { showSaveDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .height(48.dp)
                                .weight(1f)
                                .testTag("editor_save_bottom_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.save, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorialBadge(label = strings.pagesCount(state.pages.size))
                        Text(
                            text = strings.dragGridHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(
                            items = state.pages,
                            key = { _, item -> item.id }
                        ) { index, item ->
                            val isDragging = draggingId == item.id
                            EditorPageGridTile(
                                item = item,
                                index = index,
                                isDragging = isDragging,
                                dragX = if (isDragging) dragOffsetX else 0f,
                                dragY = if (isDragging) dragOffsetY else 0f,
                                viewModel = viewModel,
                                onToggleSelect = { viewModel.toggleSelection(item.id) },
                                onRotate = { viewModel.rotatePage(item.id) },
                                onDuplicate = { viewModel.duplicatePage(item.id) },
                                onDelete = { viewModel.deletePage(item.id) },
                                onBoundsChanged = { offset, size ->
                                    itemBounds[index] = offset to size
                                },
                                onDragStart = {
                                    draggingId = item.id
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
                                },
                                onDragDelta = { dx, dy ->
                                    dragOffsetX += dx
                                    dragOffsetY += dy
                                },
                                onDragEnd = {
                                    val fromIndex = state.pages.indexOfFirst { it.id == item.id }
                                    val bounds = itemBounds[fromIndex]
                                    if (fromIndex >= 0 && bounds != null) {
                                        val cx = bounds.first.x + bounds.second.width / 2f + dragOffsetX
                                        val cy = bounds.first.y + bounds.second.height / 2f + dragOffsetY
                                        val targetIndex = findGridTargetIndex(cx, cy, itemBounds, fromIndex)
                                        if (targetIndex != null && targetIndex in state.pages.indices) {
                                            viewModel.movePage(fromIndex, targetIndex)
                                        }
                                    }
                                    draggingId = null
                                    dragOffsetX = 0f
                                    dragOffsetY = 0f
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(strings.addPages, style = MaterialTheme.typography.titleLarge)
                AddPageSheetItem(
                    icon = Icons.Outlined.AddPhotoAlternate,
                    label = strings.addFromImages,
                    onClick = {
                        showAddSheet = false
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                AddPageSheetItem(
                    icon = Icons.Outlined.CameraAlt,
                    label = strings.addFromCamera,
                    onClick = {
                        showAddSheet = false
                        try {
                            val (file, uri) = repository.createCameraCaptureFileAndUri()
                            pendingCameraFile = file
                            cameraLauncher.launch(uri)
                        } catch (_: ActivityNotFoundException) {
                            onShowMessage(strings.cameraUnavailableMsg)
                        } catch (_: Throwable) {
                            onShowMessage(strings.cameraUnavailableMsg)
                        }
                    }
                )
                AddPageSheetItem(
                    icon = Icons.Outlined.PictureAsPdf,
                    label = strings.addFromAnotherPdf,
                    onClick = {
                        showAddSheet = false
                        pdfPicker.launch(arrayOf("application/pdf"))
                    }
                )
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showSaveDialog) {
        SaveModeDialog(
            canOverwrite = state.isLibraryFile,
            defaultCopyName = viewModel.suggestCopyName(),
            onSaveAsCopy = { name ->
                showSaveDialog = false
                viewModel.saveAsNewCopy(name)
            },
            onRequestOverwrite = {
                showSaveDialog = false
                viewModel.overwriteOriginal()
            },
            onDismiss = { showSaveDialog = false }
        )
    }

    if (showExtractDialog) {
        FileNameInputDialog(
            title = strings.extractSelected,
            initialName = viewModel.suggestExtractName(),
            confirmLabel = strings.extractSelected,
            onConfirm = { name ->
                showExtractDialog = false
                viewModel.extractSelected(name)
            },
            onDismiss = { showExtractDialog = false }
        )
    }

    if (showUnsavedExitDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedExitDialog = false },
            title = { Text(strings.unsavedChangesTitle) },
            text = { Text(strings.unsavedChangesBody) },
            dismissButton = {
                TextButton(
                    onClick = {
                        showUnsavedExitDialog = false
                        onBack()
                    }
                ) {
                    Text(strings.discardAndExit, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnsavedExitDialog = false
                        showSaveDialog = true
                    }
                ) {
                    Text(strings.save)
                }
            }
        )
    }

    if (state.isSaving) {
        BusyProgressDialog(
            message = strings.working,
            progress = state.progress.takeIf { it > 0f }
        )
    }

    state.error?.let { err ->
        ErrorAlertDialog(
            message = strings.errorMessage(err),
            onDismiss = viewModel::consumeError
        )
    }
}

@Composable
private fun EditorPageGridTile(
    item: EditorPageItem,
    index: Int,
    isDragging: Boolean,
    dragX: Float,
    dragY: Float,
    viewModel: PageEditorViewModel,
    onToggleSelect: () -> Unit,
    onRotate: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onBoundsChanged: (IntOffset, IntSize) -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val strings = LocalAppStrings.current
    var bitmap by remember(item.id, item.rotationDelta) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.id, item.rotationDelta) {
        bitmap = viewModel.loadThumbnail(item)
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (item.isSelected || isDragging) 2.dp else 1.dp,
            color = when {
                isDragging -> MaterialTheme.colorScheme.tertiary
                item.isSelected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 3f else 0f)
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                onBoundsChanged(
                    IntOffset(pos.x.roundToInt(), pos.y.roundToInt()),
                    coords.size
                )
            }
            .graphicsLayer {
                translationX = dragX
                translationY = dragY
                scaleX = if (isDragging) 1.05f else 1f
                scaleY = if (isDragging) 1.05f else 1f
                shadowElevation = if (isDragging) 14f else 0f
            }
            .pointerInput(item.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart() },
                    onDrag = { change, amount ->
                        change.consume()
                        onDragDelta(amount.x, amount.y)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                )
            }
            .clickable(onClick = onToggleSelect)
            .testTag("editor_page_tile_$index")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .background(Color.White)
            ) {
                val bmp = bitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = strings.pageNumberLabel(index + 1),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(4.dp)
                    )
                } else {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .size(22.dp)
                            .align(Alignment.Center)
                    )
                }

                // Selection badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (item.isSelected) Icons.Rounded.CheckCircle
                        else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = strings.selectAll,
                        tint = if (item.isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }

                // Page number pill
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                if (item.source is PageSource.ImagePage) {
                    EditorialBadge(
                        label = strings.importedImageTag,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    )
                }
            }

            // Per-page quick actions bar (48dp touch targets!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(
                    onClick = onRotate,
                    modifier = Modifier.testTag("page_rotate_$index")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                        contentDescription = strings.rotate,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
                IconButton(
                    onClick = onDuplicate,
                    modifier = Modifier.testTag("page_duplicate_$index")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = strings.duplicate,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("page_delete_$index")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = strings.delete,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun AddPageSheetItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary)
            Text(text = label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
