package com.example.photo_organizer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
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

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.READ_MEDIA_IMAGES] == true ||
            grants[Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] == true
        uiState = uiState.copy(hasPermission = granted)
        if (granted) {
            loadPhotos()
        } else {
            uiState = uiState.copy(
                loading = false,
                message = "画像の読み取り権限が必要です。"
            )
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
                    onRefresh = { loadPhotos() },
                )
            }
        }

        if (hasImagePermission()) {
            uiState = uiState.copy(hasPermission = true)
            loadPhotos()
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

    private fun loadPhotos(preferredUri: String? = null) {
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
                ?: photos.firstOrNull { it.status == PhotoStatus.UNCLASSIFIED }

            uiState = uiState.copy(
                loading = false,
                photos = photos,
                currentPhoto = currentPhoto,
                message = when {
                    photos.isEmpty() -> "対象フォルダに画像がありません。"
                    currentPhoto == null -> "未分類の画像はありません。"
                    else -> null
                }
            )
        }
    }

    private fun classifyCurrent(status: PhotoStatus) {
        val photo = uiState.currentPhoto ?: return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                database.classify(photo, status)
            }
            loadPhotos()
        }
    }

    private fun undoLastAction() {
        lifecycleScope.launch {
            val action = withContext(Dispatchers.IO) {
                database.undoLastAction()
            }
            if (action == null) {
                uiState = uiState.copy(message = "取り消せる操作がありません。")
            } else {
                loadPhotos(action.photoUri)
            }
        }
    }
}

data class OrganizerUiState(
    val hasPermission: Boolean = false,
    val loading: Boolean = true,
    val photos: List<PhotoItem> = emptyList(),
    val currentPhoto: PhotoItem? = null,
    val message: String? = null,
)

@Composable
fun PhotoOrganizerScreen(
    state: OrganizerUiState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
    onRefresh: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Header(
                totalCount = state.photos.size,
                remainingCount = state.photos.count { it.status == PhotoStatus.UNCLASSIFIED },
                onRefresh = onRefresh,
            )
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            color = MaterialTheme.colorScheme.background
        ) {
            when {
                state.loading -> LoadingView()
                !state.hasPermission -> PermissionView(onRequestPermission, onOpenAppSettings)
                state.currentPhoto != null -> PhotoClassifier(
                    photo = state.currentPhoto,
                    message = state.message,
                    onClassify = onClassify,
                    onUndo = onUndo,
                )
                else -> EmptyView(state.message ?: "表示できる画像がありません。", onUndo)
            }
        }
    }
}

@Composable
private fun Header(
    totalCount: Int,
    remainingCount: Int,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "Photo Organizer",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "未分類 $remainingCount / 全体 $totalCount",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(onClick = onRefresh) {
            Text("更新")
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
    message: String?,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
) {
    var dragTotal by remember(photo.uri) { mutableStateOf(Offset.Zero) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
            PhotoImage(photo = photo)
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = photo.fileName,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.Center) {
            Button(onClick = { onClassify(PhotoStatus.VIEWED) }) {
                Text("閲覧済み")
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(onClick = { onClassify(PhotoStatus.DELETE) }) {
                Text("削除候補")
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(onClick = { onClassify(PhotoStatus.FAVORITE) }) {
                Text("お気に入り")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = onUndo) {
            Text("一つ前を取り消す")
        }
    }
}

private fun handleSwipe(
    dragTotal: Offset,
    onClassify: (PhotoStatus) -> Unit,
    onUndo: () -> Unit,
) {
    val threshold = 120f
    val horizontal = dragTotal.x
    val vertical = dragTotal.y

    if (kotlin.math.abs(horizontal) > kotlin.math.abs(vertical)) {
        when {
            horizontal > threshold -> onUndo()
            horizontal < -threshold -> onClassify(PhotoStatus.VIEWED)
        }
    } else {
        when {
            vertical < -threshold -> onClassify(PhotoStatus.FAVORITE)
            vertical > threshold -> onClassify(PhotoStatus.DELETE)
        }
    }
}

@Composable
private fun PhotoImage(photo: PhotoItem) {
    val context = LocalContext.current
    var imageState by remember(photo.uri) { mutableStateOf<ImageLoadState>(ImageLoadState.Loading) }

    LaunchedEffect(photo.uri) {
        imageState = ImageLoadState.Loading
        imageState = withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, photo.uri)
                ImageLoadState.Loaded(ImageDecoder.decodeBitmap(source).asImageBitmap())
            } catch (exception: Exception) {
                ImageLoadState.Error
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
    data class Loaded(val bitmap: androidx.compose.ui.graphics.ImageBitmap) : ImageLoadState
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
            onRefresh = {},
        )
    }
}
