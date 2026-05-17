package com.devavrat.gpsapp

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.devavrat.gpsapp.ui.theme.GpsAppTheme
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : ComponentActivity() {
    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        enableEdgeToEdge()
        setContent {
            GpsAppTheme {
                MainScreen()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun MainScreen() {
    val permissionsState = rememberMultiplePermissionsState(
        permissions = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    )

    LaunchedEffect(Unit) {
        permissionsState.launchMultiplePermissionRequest()
    }

    if (permissionsState.allPermissionsGranted) {
        AppContent()
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Permissions required to use this app.")
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { permissionsState.launchMultiplePermissionRequest() }) {
                    Text("Grant Permissions")
                }
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var capturedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isCameraVisible by remember { mutableStateOf(true) }
    var currentLatLng by remember { mutableStateOf(LatLng(0.0, 0.0)) }
    var userLabel by remember { mutableStateOf("") }
    var mapType by remember { mutableStateOf(MapType.NORMAL) }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(currentLatLng, 15f)
    }

    // GPS Refresh Function using callback-based method to avoid await() unresolved reference
    val refreshGpsLocation = {
        val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
        try {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { location ->
                    location?.let {
                        val latLng = LatLng(it.latitude, it.longitude)
                        currentLatLng = latLng
                        scope.launch {
                            cameraPositionState.animate(
                                CameraUpdateFactory.newLatLngZoom(latLng, cameraPositionState.position.zoom)
                            )
                        }
                    }
                }
        } catch (e: SecurityException) {
            Log.e("GpsApp", "Location permission missing", e)
        }
    }

    // Initial Location fetch
    LaunchedEffect(Unit) {
        refreshGpsLocation()
    }

    // Update currentLatLng text as map moves (for coordinates overlay)
    LaunchedEffect(cameraPositionState.isMoving) {
        if (!cameraPositionState.isMoving) {
            currentLatLng = cameraPositionState.position.target
        }
    }

    val imageCapture = remember { ImageCapture.Builder().build() }

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {

        // 1. Label Input (User Text box)
        OutlinedTextField(
            value = userLabel,
            onValueChange = { userLabel = it },
            label = { Text("User Label") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.Black,
                unfocusedTextColor = Color.Black,
                focusedLabelColor = Color.Black,
                focusedBorderColor = Color.Black,
                cursorColor = Color.Black
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            singleLine = true
        )

        // 2. Camera/Photo Section (Top Half)
        Box(modifier = Modifier.weight(1f).background(Color.Black)) {
            if (isCameraVisible && capturedBitmap == null) {
                CameraPreview(imageCapture)
                Button(
                    onClick = {
                        takePhoto(context, imageCapture) { uri ->
                            capturedBitmap = uriToBitmap(context, uri)
                            isCameraVisible = false
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                ) {
                    Text("Snap Photo")
                }
            } else if (capturedBitmap != null) {
                Image(
                    bitmap = capturedBitmap!!.asImageBitmap(),
                    contentDescription = "Captured Photo",
                    modifier = Modifier.fillMaxSize()
                )
                Button(
                    onClick = {
                        capturedBitmap = null
                        isCameraVisible = true
                    },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)
                ) {
                    Text("Retake")
                }
            }
        }

        // 3. Settings Section (Map Type Selection)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Text("Map Type:", style = MaterialTheme.typography.labelSmall)
            MapTypeOption("Normal", mapType == MapType.NORMAL) { mapType = MapType.NORMAL }
            MapTypeOption("Satellite", mapType == MapType.SATELLITE) { mapType = MapType.SATELLITE }
            MapTypeOption("Terrain", mapType == MapType.TERRAIN) { mapType = MapType.TERRAIN }
        }

        // 4. Adjustable Map Section (Bottom Half)
        Box(modifier = Modifier.weight(1f)) {
            var googleMapInstance by remember { mutableStateOf<com.google.android.gms.maps.GoogleMap?>(null) }

            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = MapProperties(mapType = mapType),
                uiSettings = MapUiSettings(zoomControlsEnabled = false)
            ) {
                MapEffect(Unit) { map ->
                    googleMapInstance = map
                }
            }

            // Fixed Center Target (Visual only 📍)
            Box(
                modifier = Modifier.fillMaxSize().padding(bottom = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("📍", style = MaterialTheme.typography.headlineLarge)
            }

            // Live Lat/Long Display Overlay
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
                color = Color.Black.copy(alpha = 0.6f),
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    text = "Lat: ${"%.6f".format(currentLatLng.latitude)}, Lng: ${"%.6f".format(currentLatLng.longitude)}",
                    color = Color.White,
                    modifier = Modifier.padding(8.dp)
                )
            }

            // --- GPS Refresh Button (Bottom-Left) ---
            FloatingActionButton(
                onClick = { refreshGpsLocation() },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
                    .size(56.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = "Refresh GPS")
            }

            // --- Vertical Zoom Slider (Bottom-Right) ---
            // Linked to cameraPositionState. Manual pinch-to-zoom updates it automatically.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 100.dp, end = 8.dp)
                    .height(200.dp)
                    .width(40.dp),
                contentAlignment = Alignment.Center
            ) {
                Slider(
                    value = cameraPositionState.position.zoom.coerceIn(2f, 21f),
                    onValueChange = { newZoom ->
                        scope.launch {
                            cameraPositionState.move(CameraUpdateFactory.zoomTo(newZoom))
                        }
                    },
                    valueRange = 2f..21f,
                    modifier = Modifier
                        .graphicsLayer(rotationZ = -90f) // Vertical Rotation
                        .width(180.dp)
                )
            }

            // Final Merge Button
            Button(
                onClick = {
                    if (capturedBitmap == null) {
                        Toast.makeText(context, "Please snap a photo first", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    googleMapInstance?.snapshot { mapSnap ->
                        if (mapSnap != null) {
                            scope.launch {
                                val finalImage = stitchAndAnnotate(
                                    photo = capturedBitmap!!,
                                    map = mapSnap,
                                    latLng = currentLatLng,
                                    label = userLabel
                                )
                                saveImageToGallery(context, finalImage)
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, "Final image saved to gallery!", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
            ) {
                Text("Generate Final Image")
            }
        }
    }
}

@Composable
fun MapTypeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun CameraPreview(imageCapture: ImageCapture) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }

    LaunchedEffect(Unit) {
        val cameraProvider = ProcessCameraProvider.getInstance(context).get()
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        try {
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageCapture
            )
        } catch (e: Exception) {
            Log.e("GpsApp", "Camera binding failed", e)
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

fun takePhoto(context: Context, imageCapture: ImageCapture, onImageCaptured: (Uri) -> Unit) {
    val name = "GPS_ENUM_${System.currentTimeMillis()}"
    val contentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GpsApp")
        }
    }
    val outputOptions = ImageCapture.OutputFileOptions.Builder(
        context.contentResolver,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        contentValues
    ).build()

    imageCapture.takePicture(
        outputOptions,
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                outputFileResults.savedUri?.let { onImageCaptured(it) }
            }
            override fun onError(exception: ImageCaptureException) {
                Log.e("GpsApp", "Photo snap failed", exception)
            }
        }
    )
}

fun uriToBitmap(context: Context, uri: Uri): Bitmap? {
    return try {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it)
        }
    } catch (e: Exception) { null }
}

suspend fun stitchAndAnnotate(photo: Bitmap, map: Bitmap, latLng: LatLng, label: String): Bitmap = withContext(Dispatchers.Default) {
    val targetWidth = 1080
    val targetHalfHeight = 1080
    
    // Create new blank Bitmap (Target is 50/50 vertical merge)
    val resultBitmap = Bitmap.createBitmap(targetWidth, targetHalfHeight * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(resultBitmap)
    
    // Resize/Crop inputs to fit perfectly
    val scaledPhoto = scaleCenterCrop(photo, targetWidth, targetHalfHeight)
    val scaledMap = scaleCenterCrop(map, targetWidth, targetHalfHeight)
    
    // 1. Draw Camera Photo (Top Half)
    canvas.drawBitmap(scaledPhoto, 0f, 0f, null)
    
    // 2. Draw Map Snapshot (Bottom Half)
    canvas.drawBitmap(scaledMap, 0f, targetHalfHeight.toFloat(), null)
    
    // 3. Draw Red Pin manually in center of Map portion (since UI overlays are missed by snapshot)
    val pinPaint = Paint().apply {
        color = android.graphics.Color.RED
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    val centerX = targetWidth / 2f
    val centerYOnMap = targetHalfHeight + (targetHalfHeight / 2f)
    
    // Simple pin shape: circle + triangle pointing down
    canvas.drawCircle(centerX, centerYOnMap - 30, 20f, pinPaint)
    val path = Path().apply {
        moveTo(centerX - 20, centerYOnMap - 20)
        lineTo(centerX + 20, centerYOnMap - 20)
        lineTo(centerX, centerYOnMap + 10)
        close()
    }
    canvas.drawPath(path, pinPaint)
    
    // 4. Draw Custom Label (Top Left area) with shadow for readability
    val labelPaint = Paint().apply {
        color = android.graphics.Color.WHITE
        textSize = 60f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        isAntiAlias = true
        // Shadow readability stroke
        setShadowLayer(10f, 3f, 3f, android.graphics.Color.BLACK)
    }
    if (label.isNotEmpty()) {
        canvas.drawText(label, 50f, 120f, labelPaint)
    }

    // 5. Draw Lat/Long text at bottom of map area with semi-transparent background
    val textPaint = Paint().apply {
        color = android.graphics.Color.WHITE
        textSize = 42f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        isAntiAlias = true
    }
    val coordText = "Lat: ${"%.6f".format(latLng.latitude)} | Lng: ${"%.6f".format(latLng.longitude)}"
    val textBounds = Rect()
    textPaint.getTextBounds(coordText, 0, coordText.length, textBounds)
    
    val bgPaint = Paint().apply {
        color = android.graphics.Color.BLACK
        alpha = 150
    }
    val bgPadding = 25f
    val bgRect = RectF(
        centerX - (textBounds.width() / 2f) - bgPadding,
        (targetHalfHeight * 2) - textBounds.height() - 70f,
        centerX + (textBounds.width() / 2f) + bgPadding,
        (targetHalfHeight * 2) - 20f
    )
    canvas.drawRoundRect(bgRect, 15f, 15f, bgPaint)
    canvas.drawText(coordText, centerX - (textBounds.width() / 2f), (targetHalfHeight * 2) - 45f, textPaint)
    
    resultBitmap
}

fun scaleCenterCrop(source: Bitmap, newWidth: Int, newHeight: Int): Bitmap {
    val sourceWidth = source.width
    val sourceHeight = source.height

    val xScale = newWidth.toFloat() / sourceWidth
    val yScale = newHeight.toFloat() / sourceHeight
    val scale = max(xScale, yScale)

    val scaledWidth = scale * sourceWidth
    val scaledHeight = scale * sourceHeight

    val left = (newWidth - scaledWidth) / 2
    val top = (newHeight - scaledHeight) / 2

    val destRect = RectF(left, top, left + scaledWidth, top + scaledHeight)
    val config = source.config ?: Bitmap.Config.ARGB_8888
    val destBitmap = Bitmap.createBitmap(newWidth, newHeight, config)
    val canvas = Canvas(destBitmap)
    canvas.drawBitmap(source, null, destRect, null)
    return destBitmap
}

suspend fun saveImageToGallery(context: Context, bitmap: Bitmap) = withContext(Dispatchers.IO) {
    val name = "STAMPED_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())}.jpg"
    val contentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GpsApp")
        }
    }

    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
    uri?.let {
        try {
            context.contentResolver.openOutputStream(it)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)
            }
        } catch (e: Exception) {
            Log.e("GpsApp", "Error saving image to gallery", e)
        }
    }
}
