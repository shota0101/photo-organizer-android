package com.example.photo_organizer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.IntentSenderRequest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.photo_organizer.ui.theme.PhotoorganizerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var database: PhotoDatabaseHelper
    private lateinit var mediaStore: PhotoMediaStore

    private var uiState by mutableStateOf(OrganizerUiState())
    private var pendingDeleteUris: List<String> = emptyList()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.READ_MEDIA_IMAGES] == true ||
            grants[Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] == true
        uiState = uiState.copy(hasPermission = granted)
        if (granted) {
            initializePhotos()
        } else {
            uiState = uiState.copy(
                loading = false,
                message = "画像の読み取り権限が必要です。"
            )
        }
    }

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingDeleteUris
        pendingDeleteUris = emptyList()

        lifecycleScope.launch {
            if (result.resultCode == RESULT_OK) {
                withContext(Dispatchers.IO) {
                    database.deletePhotosByUris(uris)
                }
                loadPhotos(
                    snackbarEvent = SnackbarEvent(
                        message = "削除候補を削除しました",
                        showUndoAction = false,
                    )
                )
            } else {
                loadPhotos(
                    snackbarEvent = SnackbarEvent(
                        message = "削除はキャンセルされました",
                        showUndoAction = false,
                    )
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        database = PhotoDatabaseHelper(applicationContext)
        mediaStore = PhotoMediaStore(applicationContext)

        enableEdgeToEdge()
        setContent {
            PhotoorganizerTheme {
                PhotoOrganizerScreen(
                    state = uiState,
                    onRequestPermission = { requestImagePermission() },
                    onOpenAppSettings = { openAppSettings() },
                    onClassify = { classifyCurrent(it) },
                    onUndo = { undoLastAction() },
                )
            }
        }

        if (hasImagePermission()) {
            uiState = uiState.copy(hasPermission = true)
            initializePhotos()
        } else {
            uiState = uiState.copy(hasPermission = false, loading = false)
            requestImagePermission()
        }
    }

    private fun hasImagePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_MEDIA_IMAGES
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestImagePermission() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
        )
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }

    private fun initializePhotos() {
        uiState = uiState.copy(loading = true, message = null)
        lifecycleScope.launch {
            val deleteCandidates = withContext(Dispatchers.IO) {
                database.listPhotos()
                    .filter { it.status == PhotoStatus.DELETE }
                    .map { it.uri.toString() }
            }

            if (deleteCandidates.isEmpty()) {
                loadPhotos()
            } else {
                requestDeleteCandidates(deleteCandidates)
            }
        }
    }

    private fun requestDeleteCandidates(uris: List<String>) {
        val parsedUris = uris.map(Uri::parse)
        val deleteRequest = android.provider.MediaStore.createDeleteRequest(
            contentResolver,
            parsedUris
        )
        pendingDeleteUris = uris
        deleteRequestLauncher.launch(
            IntentSenderRequest.Builder(deleteRequest.intentSender).build()
        )
    }

    private fun classifyCurrent(status: PhotoStatus) {
        val photo = uiState.currentPhoto ?: return
        lifecycleScope.launch {
            val classifiedAt = System.currentTimeMillis()
            withContext(Dispatchers.IO) {
                database.classify(photo, status, classifiedAt)
            }
            val newClassifiedAt = status.toClassifiedAt(classifiedAt)
            val updatedPhotos = uiState.photos.map {
                if (it.uri == photo.uri) {
                    it.copy(status = status, classifiedAt = newClassifiedAt)
                } else {
                    it
                }
            }
            val nextPhoto = updatedPhotos.nextUnclassifiedPhotoAfter(photo)

            uiState = uiState.copy(
                loading = false,
                photos = updatedPhotos,
                currentPhoto = nextPhoto,
                message = if (nextPhoto == null) "未分類の画像はありません。" else null,
                snackbarEvent = SnackbarEvent(
                    message = "${status.label}にしました",
                    showUndoAction = true,
                )
            )
        }
    }

    private fun undoLastAction() {
        lifecycleScope.launch {
            val action = withContext(Dispatchers.IO) {
                database.undoLastAction()
            }
            if (action == null) {
                uiState = uiState.copy(
                    snackbarEvent = SnackbarEvent(
                        message = "取り消せる操作がありません。",
                        showUndoAction = false,
                    )
                )
            } else {
                val updatedPhotos = uiState.photos.map {
                    if (it.uri.toString() == action.photoUri) {
                        it.copy(
                            status = action.previousStatus,
                            classifiedAt = action.previousClassifiedAt,
                        )
                    } else {
                        it
                    }
                }
                uiState = uiState.copy(
                    loading = false,
                    photos = updatedPhotos,
                    currentPhoto = updatedPhotos.firstOrNull { it.uri.toString() == action.photoUri },
                    message = null,
                )
            }
        }
    }

    private fun loadPhotos(
        preferredUri: String? = null,
        snackbarEvent: SnackbarEvent? = null,
    ) {
        uiState = uiState.copy(loading = true, message = null)
        lifecycleScope.launch {
            val photos = withContext(Dispatchers.IO) {
                val discovered = mediaStore.loadCrossPhotos()
                database.upsertDiscoveredPhotos(discovered)
                val discoveredUris = discovered.map { it.uri.toString() }.toSet()
                database.listPhotos().filter { it.uri.toString() in discoveredUris }
            }
            val currentPhoto = preferredUri
                ?.let { uri -> photos.firstOrNull { it.uri.toString() == uri } }
                ?: photos.nextUnclassifiedPhoto()

            uiState = uiState.copy(
                loading = false,
                photos = photos,
                currentPhoto = currentPhoto,
                message = when {
                    photos.isEmpty() -> "対象フォルダに画像がありません。"
                    currentPhoto == null -> "未分類の画像はありません。"
                    else -> null
                },
                snackbarEvent = snackbarEvent ?: uiState.snackbarEvent,
            )
        }
    }
}

data class OrganizerUiState(
    val hasPermission: Boolean = false,
    val loading: Boolean = true,
    val photos: List<PhotoItem> = emptyList(),
    val currentPhoto: PhotoItem? = null,
    val message: String? = null,
    val snackbarEvent: SnackbarEvent? = null,
)

data class SnackbarEvent(
    val id: Long = System.nanoTime(),
    val message: String,
    val showUndoAction: Boolean,
)

@Composable
fun PhotoOrganizerScreen(
    state: OrganizerUiState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val imageCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val nextPhoto = remember(state.photos, state.currentPhoto) {
        state.photos.nextUnclassifiedPhotoAfter(state.currentPhoto)
    }

    LaunchedEffect(state.snackbarEvent?.id) {
        val event = state.snackbarEvent ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = event.message,
            actionLabel = if (event.showUndoAction) "取り消す" else null,
            duration = SnackbarDuration.Short,
        )
        if (event.showUndoAction && result == SnackbarResult.ActionPerformed) {
            onUndo()
        }
    }

    LaunchedEffect(state.currentPhoto?.uri, nextPhoto?.uri) {
        val keepKeys = listOfNotNull(
            state.currentPhoto?.uri?.toString(),
            nextPhoto?.uri?.toString(),
        ).toSet()
        imageCache.keys.toList().forEach { key ->
            if (key !in keepKeys) imageCache.remove(key)
        }

        val photoToPreload = nextPhoto ?: return@LaunchedEffect
        val key = photoToPreload.uri.toString()
        if (imageCache[key] == null) {
            decodeImageBitmap(context, photoToPreload.uri)?.let { imageCache[key] = it }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { _ ->
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            when {
                state.loading -> LoadingView()
                !state.hasPermission -> PermissionView(onRequestPermission, onOpenAppSettings)
                state.currentPhoto != null -> PhotoClassifier(
                    photo = state.currentPhoto,
                    imageCache = imageCache,
                    onClassify = onClassify,
                    onUndo = onUndo,
                )
                else -> EmptyView(state.message ?: "表示できる画像がありません。", onUndo)
            }
        }
    }
}

@Composable
private fun LoadingView() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun PermissionView(
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("画像の読み取り権限が必要です。")
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRequestPermission) {
            Text("権限をリクエスト")
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = onOpenAppSettings) {
            Text("アプリ設定を開く")
        }
    }
}

@Composable
private fun EmptyView(message: String, onUndo: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message)
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onUndo) {
            Text("一つ前を取り消す")
        }
    }
}

@Composable
private fun PhotoClassifier(
    photo: PhotoItem,
    imageCache: MutableMap<String, ImageBitmap>,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
) {
    var dragTotal by remember(photo.uri) { mutableStateOf(Offset.Zero) }
    val swipePreview = remember(dragTotal) { dragTotal.toSwipePreview() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(photo.uri) {
                detectDragGestures(
                    onDragStart = { dragTotal = Offset.Zero },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragTotal += dragAmount
                    },
                    onDragEnd = {
                        handleSwipe(dragTotal, onClassify, onUndo)
                        dragTotal = Offset.Zero
                    },
                    onDragCancel = { dragTotal = Offset.Zero },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        PhotoImage(photo = photo, imageCache = imageCache)
        if (photo.status == PhotoStatus.FAVORITE) {
            FavoriteBadge(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
            )
        }
        if (swipePreview != null) {
            SwipeLabel(preview = swipePreview)
        }
    }
}

@Composable
private fun FavoriteBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(48.dp)
            .background(Color.Black.copy(alpha = 0.42f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "♥",
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SwipeLabel(preview: SwipePreview) {
    val background = if (preview.isReady) {
        preview.readyColor.copy(alpha = 0.82f)
    } else {
        Color.Black.copy(alpha = 0.48f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background.copy(alpha = if (preview.isReady) 0.24f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = preview.label,
            modifier = Modifier
                .background(background)
                .padding(horizontal = 24.dp, vertical = 14.dp),
            color = Color.White,
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

private fun handleSwipe(
    dragTotal: Offset,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
) {
    val preview = dragTotal.toSwipePreview()
    if (preview?.isReady != true) return

    when (preview.action) {
        SwipeAction.FAVORITE -> onClassify(PhotoStatus.FAVORITE)
        SwipeAction.DELETE -> onClassify(PhotoStatus.DELETE)
        SwipeAction.VIEWED -> onClassify(PhotoStatus.VIEWED)
        SwipeAction.UNDO -> onUndo()
    }
}

private fun Offset.toSwipePreview(): SwipePreview? {
    val horizontal = x
    val vertical = y
    val distance = maxOf(kotlin.math.abs(horizontal), kotlin.math.abs(vertical))
    if (distance < 24f) return null

    val action = if (kotlin.math.abs(horizontal) > kotlin.math.abs(vertical)) {
        if (horizontal > 0) SwipeAction.DELETE else SwipeAction.VIEWED
    } else {
        if (vertical < 0) SwipeAction.FAVORITE else SwipeAction.UNDO
    }

    return SwipePreview(
        action = action,
        label = action.label,
        isReady = distance >= SWIPE_THRESHOLD,
        readyColor = action.readyColor,
    )
}

private enum class SwipeAction(
    val label: String,
    val readyColor: Color,
) {
    FAVORITE("FAVORITE", Color(0xFF2E7D32)),
    DELETE("DELETE", Color(0xFFC62828)),
    VIEWED("VIEWED", Color(0xFF1565C0)),
    UNDO("UNDO", Color(0xFF6A1B9A)),
}

private data class SwipePreview(
    val action: SwipeAction,
    val label: String,
    val isReady: Boolean,
    val readyColor: Color,
)

private val PhotoStatus.label: String
    get() = when (this) {
        PhotoStatus.UNCLASSIFIED -> "未分類"
        PhotoStatus.FAVORITE -> "FAVORITE"
        PhotoStatus.DELETE -> "DELETE"
        PhotoStatus.VIEWED -> "VIEWED"
    }

private fun PhotoStatus.toClassifiedAt(now: Long): Long? {
    return if (this == PhotoStatus.UNCLASSIFIED) null else now
}

private const val SWIPE_THRESHOLD = 120f

@Composable
private fun PhotoImage(
    photo: PhotoItem,
    imageCache: MutableMap<String, ImageBitmap>,
) {
    val context = LocalContext.current
    val cachedImage = imageCache[photo.uri.toString()]
    var imageState by remember(photo.uri) {
        mutableStateOf<ImageLoadState>(
            cachedImage?.let { ImageLoadState.Loaded(it) } ?: ImageLoadState.Loading
        )
    }

    LaunchedEffect(photo.uri, cachedImage) {
        if (cachedImage != null) {
            imageState = ImageLoadState.Loaded(cachedImage)
        } else {
            imageState = ImageLoadState.Loading
            val decodedImage = decodeImageBitmap(context, photo.uri)
            imageState = if (decodedImage == null) {
                ImageLoadState.Error
            } else {
                imageCache[photo.uri.toString()] = decodedImage
                ImageLoadState.Loaded(decodedImage)
            }
        }
    }

    when (val state = imageState) {
        ImageLoadState.Error -> Text(
            text = "画像を読み込めませんでした。",
            color = Color.White,
        )
        ImageLoadState.Loading -> CircularProgressIndicator()
        is ImageLoadState.Loaded -> Image(
            bitmap = state.bitmap,
            contentDescription = photo.fileName,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
    }
}

private sealed interface ImageLoadState {
    data object Loading : ImageLoadState
    data object Error : ImageLoadState
    data class Loaded(val bitmap: ImageBitmap) : ImageLoadState
}

private suspend fun decodeImageBitmap(context: Context, uri: Uri): ImageBitmap? {
    return withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source).asImageBitmap()
        } catch (exception: Exception) {
            null
        }
    }
}

private fun List<PhotoItem>.nextUnclassifiedPhoto(): PhotoItem? {
    return firstOrNull { it.status == PhotoStatus.UNCLASSIFIED }
}

private fun List<PhotoItem>.nextUnclassifiedPhotoAfter(currentPhoto: PhotoItem?): PhotoItem? {
    if (currentPhoto == null) return nextUnclassifiedPhoto()
    val currentIndex = indexOfFirst { it.uri == currentPhoto.uri }
    val afterCurrent = drop(currentIndex + 1)
        .firstOrNull { it.status == PhotoStatus.UNCLASSIFIED }
    return afterCurrent ?: firstOrNull {
        it.uri != currentPhoto.uri && it.status == PhotoStatus.UNCLASSIFIED
    }
}

@Preview(showBackground = true)
@Composable
fun PhotoOrganizerPreview() {
    PhotoorganizerTheme {
        PhotoOrganizerScreen(
            state = OrganizerUiState(
                hasPermission = true,
                loading = false,
                photos = emptyList(),
                currentPhoto = null,
                message = "未分類の画像はありません。",
            ),
            onRequestPermission = {},
            onOpenAppSettings = {},
            onClassify = {},
            onUndo = {},
        )
    }
}
